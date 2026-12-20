package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.data.IPEDSource;
import iped.rcp.core.session.EngineTempFolder;
import iped.rcp.viewers.office.OfficeInstallation;
import iped.rcp.viewers.office.OfficeProfile;

/**
 * The shared synthetic case of the Office viewer legs (task T095, step 1/4; the
 * later steps of the wave extend it and reuse it): documents of known content,
 * processed once per run by the release ({@code -Diped.install.dir}) into a
 * case cached under {@code target/office-fixtures/case}, reused by every class
 * of the run that needs it (a marker file holds the version of the fixture
 * list; a new list processes again).
 *
 * <ul>
 * <li>Flat ODF files (a text, a spreadsheet with two sheets and a presentation
 * with two slides, with the terms {@value #TERM_ALPHA} and {@value #TERM_BETA};
 * since step 3/4 the first term is in several paragraphs, in two sheets — twice
 * in the first one, in adjacent cells — and on both slides, for the hit legs),
 * written as XML with the JDK, converted by the office of the legs
 * ({@code -DlibreOfficePath}) in headless mode into DOCX, XLSX, ODS, PPTX,
 * PPS and PPSX (since step 2/4 the PPSX gets the content type of a slide show,
 * which LibreOffice 6.1 does not write), with a throwaway profile (the hardened profile of the viewer:
 * no lock files, no macros, a dead proxy) in the engine temporary folder of
 * the harness, a short path (under {@code target/} the files of the profile
 * pass the 260 characters LibreOffice 6.1 handles, and its first start
 * hangs); the test stops the process tree of each conversion and deletes its
 * folders.</li>
 * <li>A hand-written CSV and, since step 2/4, a hand-written minimal ASCII DXF
 * (typed {@code image/vnd.dxf} by the processing, opened in Draw by the
 * office).</li>
 * <li>{@code test_mockDoc1.docx} and {@code test_dbf.dbf} of the parser fixtures
 * ({@code iped-parsers-impl/src/test/resources/test-files}).</li>
 * <li>Since step 4/4, for the CAD and referenced file viewers: a synthetic
 * AutoCAD drawing ({@value #CAD_DWG}: the header {@code AC1015} of an AutoCAD
 * 2000 file, which Tika types {@code image/vnd.dwg}, and padding; no real
 * drawing, CaffViewer never opens it in the legs) and the {@code test_known.met}
 * of the parser fixtures as {@value #KNOWN_MET}, whose entries
 * ({@code application/x-emule-known-met-entry}) reference files by an
 * {@code edonkey} hash the processing does not compute: references the case
 * does not have.</li>
 * <li>Since task T142, one item of every family of the viewers of the Preview
 * that the shared case did not have, for {@code ViewerStackTest}: the images of
 * the parser fixtures (PNG, JPEG, GIF and TIFF), a hand-written HTML page
 * ({@value #HTML_PAGE}: the terms {@value #TERM_HTML} and
 * {@value #TERM_HTML_SECOND} on a page that a green block fills), a generated
 * WAV of one second of silence ({@value #AUDIO_WAV}), an e-mail
 * ({@code test_rfc822}), an Outlook message ({@code test_msgSample.msg}), a PDF
 * ({@code test_pdfResumes.pdf}), a plain text no viewer takes
 * ({@value #PLAIN_TEXT}) and the chat databases of the parser fixtures under
 * the names their parsers expect: WhatsApp ({@code msgstore.db} and
 * {@code wa.db}), Telegram ({@code cache4.db} with its {@code userconfing.xml})
 * and Skype ({@code main.db}).</li>
 * </ul>
 * Without an office ({@code null}) the conversions are skipped, and the case
 * has everything else (its version marker says so, so a run with an office
 * processes it again). The processing runs as in {@code GoToChatTest}, with
 * the default configuration of the release and a home, a temporary folder and
 * a log of its own, so the {@code ~/.iped} of the user is not written. Never
 * POI here: the wrapper exports only POI {@code hsmf}, {@code hmef} and
 * {@code util}.
 */
final class OfficeFixtures {

    private static final Logger LOGGER = LoggerFactory.getLogger(OfficeFixtures.class);

    /** The version of the fixture list: change it when the list changes, so the case is processed again. */
    static final String VERSION = "T142-1"; //$NON-NLS-1$

    /** The suffix of the version of a case processed without an office (no converted documents). */
    private static final String NO_OFFICE = "-no-office"; //$NON-NLS-1$

    /** A term of every known-content document. */
    static final String TERM_ALPHA = "ipedofficealpha"; //$NON-NLS-1$

    /** A second term, in the second paragraph, sheet and slide. */
    static final String TERM_BETA = "ipedofficebeta"; //$NON-NLS-1$

    /** The type of a DOCX item. */
    static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"; //$NON-NLS-1$

    /** The converted text document, in the evidence. */
    static final String TEXT_DOCX = "office-text.docx"; //$NON-NLS-1$

    /** The parser fixture, in the evidence. */
    static final String MOCK_DOCX = "mockDoc1.docx"; //$NON-NLS-1$

    /**
     * The documents of known content of each type of the Office legs (step 2/4),
     * by their names in the evidence: the converted text, spreadsheet and
     * presentation, the hand-written CSV and DXF and the dBase file of the
     * parser fixtures.
     */
    static final String SHEETS_XLSX = "office-sheets.xlsx"; //$NON-NLS-1$
    static final String SHEETS_ODS = "office-sheets.ods"; //$NON-NLS-1$
    static final String SLIDES_PPTX = "office-slides.pptx"; //$NON-NLS-1$
    static final String SLIDES_PPS = "office-slides.pps"; //$NON-NLS-1$
    static final String SLIDES_PPSX = "office-slides.ppsx"; //$NON-NLS-1$
    static final String TABLE_CSV = "office-table.csv"; //$NON-NLS-1$
    static final String TABLE_DBF = "office-table.dbf"; //$NON-NLS-1$
    static final String DRAWING_DXF = "office-drawing.dxf"; //$NON-NLS-1$

    /** The synthetic AutoCAD drawing of the CAD leg (step 4/4), in the evidence. */
    static final String CAD_DWG = "drawing.dwg"; //$NON-NLS-1$

    /** The eMule list of the referenced file leg (step 4/4), in the evidence. */
    static final String KNOWN_MET = "known.met"; //$NON-NLS-1$

    /** The type of the entries of an eMule known.met list, which the referenced file viewer takes. */
    static final String KNOWN_MET_ENTRY = "application/x-emule-known-met-entry"; //$NON-NLS-1$

    /** The images of the parser fixtures (task T142), in the evidence. */
    static final String IMAGE_PNG = "image.png"; //$NON-NLS-1$
    static final String IMAGE_JPEG = "image.jpg"; //$NON-NLS-1$
    static final String IMAGE_GIF = "image.gif"; //$NON-NLS-1$
    static final String IMAGE_TIFF = "image.tiff"; //$NON-NLS-1$

    /** The hand-written HTML page (task T142), in the evidence. */
    static final String HTML_PAGE = "stack-page.html"; //$NON-NLS-1$

    /** A term of the HTML page: three times in its text. */
    static final String TERM_HTML = "ipedstackgamma"; //$NON-NLS-1$

    /** A second term of the HTML page: once. */
    static final String TERM_HTML_SECOND = "ipedstackdelta"; //$NON-NLS-1$

    /** The green of the block that fills the HTML page (the render check of VW-14). */
    static final int[] HTML_GREEN = { 0, 180, 0 };

    /** The generated WAV (task T142), in the evidence. */
    static final String AUDIO_WAV = "audio.wav"; //$NON-NLS-1$

    /** The e-mail, the Outlook message and the PDF of the parser fixtures (task T142), in the evidence. */
    static final String MAIL_EML = "mail.eml"; //$NON-NLS-1$
    static final String OUTLOOK_MSG = "outlook.msg"; //$NON-NLS-1$
    static final String DOCUMENT_PDF = "document.pdf"; //$NON-NLS-1$

    /** A plain text, which no viewer of the Preview takes (task T142), in the evidence. */
    static final String PLAIN_TEXT = "notes.txt"; //$NON-NLS-1$

    /** The chat databases of the parser fixtures (task T142), by their names in the evidence. */
    static final Map<String, String> CHAT_DATABASES = chatDatabases();

    private static final String TEST_FILES = "iped-parsers/iped-parsers-impl/src/test/resources/test-files"; //$NON-NLS-1$

    private static final Duration PROCESSING_TIMEOUT = Duration.ofMinutes(20);
    private static final Duration CONVERSION_TIMEOUT = Duration.ofMinutes(2);

    private OfficeFixtures() {
    }

    /**
     * The folder of the build of this module: the parent of the files the
     * harness points into it ({@code -Diped.rcp.recentcases.file}).
     */
    static Path targetDir() {
        String recent = System.getProperty("iped.rcp.recentcases.file"); //$NON-NLS-1$
        if (recent == null || recent.isBlank()) {
            return null;
        }
        return Path.of(recent.trim()).toAbsolutePath().getParent();
    }

    /** The folder of the fixtures: {@code target/office-fixtures}. */
    static Path folder() {
        Path target = targetDir();
        return target == null ? null : target.resolve("office-fixtures"); //$NON-NLS-1$
    }

    /**
     * The synthetic case, processed now when the cache does not have this
     * version of it.
     *
     * @param office      the office of the legs, for the conversions, or
     *                    {@code null}: the case without the converted
     *                    documents (task T142)
     * @param installRoot the release that processes the case
     * @return the case folder
     */
    static synchronized Path syntheticCase(OfficeInstallation office, Path installRoot) throws Exception {
        Path folder = folder();
        assertTrue("the harness points no file into target/ (-Diped.rcp.recentcases.file)", folder != null);
        Path caseDir = folder.resolve("case"); //$NON-NLS-1$
        Path marker = folder.resolve("case.ready"); //$NON-NLS-1$
        String version = office == null ? VERSION + NO_OFFICE : VERSION;
        if (Files.isRegularFile(marker) && version.equals(Files.readString(marker, StandardCharsets.UTF_8).trim())
                && Files.isDirectory(caseDir.resolve(IPEDSource.MODULE_DIR))) {
            return caseDir;
        }
        deleteTree(folder);
        Files.createDirectories(folder);
        Path evidence = Files.createDirectories(folder.resolve("evidence")); //$NON-NLS-1$
        // the profile of the conversions in a short folder: under target/ the paths of a profile of
        // LibreOffice 6.1 pass 260 characters, and the office hangs at its first start (spike S3)
        Path session = EngineTempFolder.ofThisJvm().orElse(null);
        assertTrue("no engine temporary folder in this JVM for the profile of the conversions", session != null);
        Path convert = session.resolve("office-conv-" + Long.toHexString(System.nanoTime())); //$NON-NLS-1$
        long start = System.nanoTime();
        generate(office, evidence, folder.resolve("sources"), convert); //$NON-NLS-1$
        long generated = System.nanoTime();
        process(installRoot, evidence, caseDir, Files.createDirectories(folder.resolve("processing"))); //$NON-NLS-1$
        Files.writeString(marker, version, StandardCharsets.UTF_8);
        LOGGER.info("T095: Office fixtures generated in {} s and processed by the release into {} in {} s", //$NON-NLS-1$
                TimeUnit.NANOSECONDS.toSeconds(generated - start), caseDir,
                TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - generated));
        return caseDir;
    }

    /**
     * Writes the documents of known content into {@code evidence}: the flat ODF
     * sources in {@code sources}, converted with the profile and the temporary
     * folder of the office in {@code convert} (a short folder, deleted at the
     * end; no conversion without an office), and the other fixtures.
     */
    static void generate(OfficeInstallation office, Path evidence, Path sources, Path convert) throws Exception {
        Files.createDirectories(sources);
        Path text = write(sources.resolve("office-text.fodt"), fodt()); //$NON-NLS-1$
        Path sheets = write(sources.resolve("office-sheets.fods"), fods()); //$NON-NLS-1$
        Path slides = write(sources.resolve("office-slides.fodp"), fodp()); //$NON-NLS-1$
        if (office != null) {
            Map<String, Path> conversions = new LinkedHashMap<>();
            conversions.put("docx", text); //$NON-NLS-1$
            conversions.put("xlsx", sheets); //$NON-NLS-1$
            conversions.put("ods", sheets); //$NON-NLS-1$
            conversions.put("pptx", slides); //$NON-NLS-1$
            conversions.put("pps", slides); //$NON-NLS-1$
            conversions.put("ppsx", slides); //$NON-NLS-1$
            Path profile = convert.resolve("u"); //$NON-NLS-1$
            Path temp = Files.createDirectories(convert.resolve("t")); //$NON-NLS-1$
            OfficeProfile.write(profile, temp);
            try {
                for (Map.Entry<String, Path> conversion : conversions.entrySet()) {
                    convert(office, profile, temp, conversion.getValue(), conversion.getKey(), evidence);
                }
            } finally {
                deleteTree(convert);
            }
            // LibreOffice 6.1 writes its PPSX with the content type of a presentation, which the
            // processing types as a PPTX: the fixture gets the content type of a slide show, as
            // PowerPoint writes it (step 2/4)
            makeSlideShow(evidence.resolve(SLIDES_PPSX));
        }
        Files.writeString(evidence.resolve(TABLE_CSV), CSV, StandardCharsets.UTF_8);
        Files.copy(repositoryFile("test_mockDoc1.docx"), evidence.resolve(MOCK_DOCX), //$NON-NLS-1$
                StandardCopyOption.REPLACE_EXISTING);
        Files.copy(repositoryFile("test_dbf.dbf"), evidence.resolve(TABLE_DBF), //$NON-NLS-1$
                StandardCopyOption.REPLACE_EXISTING);
        // step 2/4: a minimal ASCII DXF written by hand, which the processing types image/vnd.dxf
        // (format=ascii) and the office opens in Draw
        Files.writeString(evidence.resolve(DRAWING_DXF), dxf(), StandardCharsets.US_ASCII);
        // step 4/4: a synthetic AutoCAD drawing for the CAD viewer and an eMule list whose entries
        // reference files the case does not have, for the referenced file viewer
        Files.write(evidence.resolve(CAD_DWG), dwg());
        Files.copy(repositoryFile("test_known.met"), evidence.resolve(KNOWN_MET), //$NON-NLS-1$
                StandardCopyOption.REPLACE_EXISTING);
        // task T142: an item of every family of the viewers of the Preview the case did not have
        copy("test_lenaPng.png", evidence.resolve(IMAGE_PNG)); //$NON-NLS-1$
        copy("test_lenaJpeg.jpg", evidence.resolve(IMAGE_JPEG)); //$NON-NLS-1$
        copy("test_horseGif.gif", evidence.resolve(IMAGE_GIF)); //$NON-NLS-1$
        copy("test_lenaTiff.tiff", evidence.resolve(IMAGE_TIFF)); //$NON-NLS-1$
        Files.writeString(evidence.resolve(HTML_PAGE), htmlPage(), StandardCharsets.UTF_8);
        Files.write(evidence.resolve(AUDIO_WAV), wav());
        copy("test_rfc822", evidence.resolve(MAIL_EML)); //$NON-NLS-1$
        copy("test_msgSample.msg", evidence.resolve(OUTLOOK_MSG)); //$NON-NLS-1$
        copy("test_pdfResumes.pdf", evidence.resolve(DOCUMENT_PDF)); //$NON-NLS-1$
        Files.writeString(evidence.resolve(PLAIN_TEXT), "Plain notes of the IPED viewer stack fixture.\r\n", //$NON-NLS-1$
                StandardCharsets.UTF_8);
        for (Map.Entry<String, String> database : CHAT_DATABASES.entrySet()) {
            copy(database.getValue(), evidence.resolve(database.getKey()));
        }
        if (office != null) {
            assertTrue("the office must convert the text into " + TEXT_DOCX,
                    Files.isRegularFile(evidence.resolve(TEXT_DOCX)));
        }
    }

    private static void copy(String fixture, Path target) throws IOException {
        Files.copy(repositoryFile(fixture), target, StandardCopyOption.REPLACE_EXISTING);
    }

    /** The chat databases of the parser fixtures, by the names their parsers expect. */
    private static Map<String, String> chatDatabases() {
        Map<String, String> databases = new LinkedHashMap<>();
        databases.put("msgstore.db", "test_whatsAppMsgStore.db"); //$NON-NLS-1$ //$NON-NLS-2$
        databases.put("wa.db", "test_whatsApp.db"); //$NON-NLS-1$ //$NON-NLS-2$
        databases.put("cache4.db", "test_telegramCache4.db"); //$NON-NLS-1$ //$NON-NLS-2$
        databases.put("userconfing.xml", "test_telegramUserConfing.xml"); //$NON-NLS-1$ //$NON-NLS-2$
        databases.put("main.db", "test_skypeMain.db"); //$NON-NLS-1$ //$NON-NLS-2$
        return databases;
    }

    /**
     * The hand-written HTML page: a green block that fills the page holds three
     * paragraphs with {@value #TERM_HTML} three times and
     * {@value #TERM_HTML_SECOND} once.
     */
    static String htmlPage() {
        return "<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\"><title>IPED viewer stack</title>\n" //$NON-NLS-1$
                + "<style>html,body{margin:0;padding:0;height:100%}" //$NON-NLS-1$
                + "#block{position:fixed;left:0;top:0;right:0;bottom:0;background:rgb(" + HTML_GREEN[0] + "," //$NON-NLS-1$ //$NON-NLS-2$
                + HTML_GREEN[1] + "," + HTML_GREEN[2] + ");color:#000;font-size:12px}</style></head>\n" //$NON-NLS-1$ //$NON-NLS-2$
                + "<body><div id=\"block\"><p>The first " + TERM_HTML + " paragraph of the stack page.</p>\n" //$NON-NLS-1$ //$NON-NLS-2$
                + "<p>The second has " + TERM_HTML + " and " + TERM_HTML_SECOND + ".</p>\n" //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + "<p>The last " + TERM_HTML + ".</p></div></body></html>\n"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * One second of silence as a WAV of 8 kHz, 8 bits, mono: the header of a
     * RIFF file and its samples, written by hand (no {@code javax.sound}).
     */
    static byte[] wav() {
        int rate = 8_000;
        int samples = rate;
        java.nio.ByteBuffer out = java.nio.ByteBuffer.allocate(44 + samples).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        out.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + samples); //$NON-NLS-1$
        out.put("WAVE".getBytes(StandardCharsets.US_ASCII)); //$NON-NLS-1$
        out.put("fmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1).putShort((short) 1); //$NON-NLS-1$
        out.putInt(rate).putInt(rate).putShort((short) 1).putShort((short) 8);
        out.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(samples); //$NON-NLS-1$
        for (int i = 0; i < samples; i++) {
            out.put((byte) 0x80);
        }
        return out.array();
    }

    /**
     * Converts {@code source} into {@code format} in {@code out} with the
     * office in headless mode, then stops whatever is left of its process
     * tree.
     */
    private static void convert(OfficeInstallation office, Path profile, Path temp, Path source, String format,
            Path out) throws Exception {
        String profileUrl = profile.toAbsolutePath().toUri().toASCIIString();
        if (profileUrl.endsWith("/")) { //$NON-NLS-1$
            profileUrl = profileUrl.substring(0, profileUrl.length() - 1);
        }
        List<String> command = List.of(office.launcher().toString(), "-env:UserInstallation=" + profileUrl, //$NON-NLS-1$
                "--headless", "--invisible", "--nologo", "--nodefault", "--norestore", "--nolockcheck", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
                "--convert-to", format, "--outdir", out.toString(), source.toString()); //$NON-NLS-1$ //$NON-NLS-2$
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD);
        for (String variable : List.of("TMP", "TEMP", "TMPDIR")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            builder.environment().put(variable, temp.toString());
        }
        Process process = builder.start();
        List<ProcessHandle> tree = new ArrayList<>();
        boolean exited;
        long deadline = System.nanoTime() + CONVERSION_TIMEOUT.toNanos();
        while (!(exited = process.waitFor(200, TimeUnit.MILLISECONDS)) && System.nanoTime() - deadline < 0) {
            process.descendants().forEach(tree::add);
        }
        process.descendants().forEach(tree::add);
        for (ProcessHandle handle : tree) {
            handle.destroyForcibly();
        }
        if (!exited) {
            process.destroyForcibly();
        }
        for (ProcessHandle handle : tree) {
            handle.onExit().get(30, TimeUnit.SECONDS);
        }
        process.onExit().get(30, TimeUnit.SECONDS);
        String name = source.getFileName().toString();
        Path converted = out.resolve(name.substring(0, name.lastIndexOf('.') + 1) + format);
        LOGGER.info("T095: {} converted into {} (exit {}): {}", name, format, exited ? process.exitValue() : "killed", //$NON-NLS-1$ //$NON-NLS-2$
                Files.isRegularFile(converted));
    }

    private static Path write(Path file, String xml) throws IOException {
        Files.writeString(file, xml, StandardCharsets.UTF_8);
        return file;
    }

    private static final String NS = " xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\"" //$NON-NLS-1$
            + " xmlns:text=\"urn:oasis:names:tc:opendocument:xmlns:text:1.0\"" //$NON-NLS-1$
            + " xmlns:table=\"urn:oasis:names:tc:opendocument:xmlns:table:1.0\"" //$NON-NLS-1$
            + " xmlns:draw=\"urn:oasis:names:tc:opendocument:xmlns:drawing:1.0\"" //$NON-NLS-1$
            + " xmlns:presentation=\"urn:oasis:names:tc:opendocument:xmlns:presentation:1.0\"" //$NON-NLS-1$
            + " xmlns:svg=\"urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0\""; //$NON-NLS-1$

    private static String document(String mimetype, String body) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<office:document" + NS //$NON-NLS-1$
                + " office:version=\"1.2\" office:mimetype=\"" + mimetype + "\">\n<office:body>\n" + body //$NON-NLS-1$ //$NON-NLS-2$
                + "\n</office:body>\n</office:document>\n"; //$NON-NLS-1$
    }

    /** The hand-written CSV: the first term in the second row, the second term in the third. */
    static final String CSV = "name,value\r\n" + TERM_ALPHA + ",1\r\n" + TERM_BETA + ",2\r\n"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    /** A text: three paragraphs, the first term in the first two, the second term in the last two. */
    static String fodt() {
        return document("application/vnd.oasis.opendocument.text", "<office:text>" //$NON-NLS-1$ //$NON-NLS-2$
                + "<text:p>IPED Office viewer fixture: " + TERM_ALPHA + " in the first paragraph.</text:p>" //$NON-NLS-1$ //$NON-NLS-2$
                + "<text:p>The second paragraph has " + TERM_ALPHA + " and " + TERM_BETA + ".</text:p>" //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + "<text:p>The third paragraph has " + TERM_BETA + ".</text:p>" //$NON-NLS-1$ //$NON-NLS-2$
                + "</office:text>"); //$NON-NLS-1$
    }

    /**
     * A spreadsheet: the first term in two sheets — in the first one twice, in
     * adjacent cells of a column (A1 and A2, after a word in A2) —, the second
     * term in the second sheet.
     */
    static String fods() {
        return document("application/vnd.oasis.opendocument.spreadsheet", "<office:spreadsheet>" //$NON-NLS-1$ //$NON-NLS-2$
                + "<table:table table:name=\"First\"><table:table-row>" //$NON-NLS-1$
                + "<table:table-cell office:value-type=\"string\"><text:p>" + TERM_ALPHA + "</text:p></table:table-cell>" //$NON-NLS-1$ //$NON-NLS-2$
                + "<table:table-cell office:value-type=\"float\" office:value=\"42\"><text:p>42</text:p></table:table-cell>" //$NON-NLS-1$
                + "</table:table-row><table:table-row>" //$NON-NLS-1$
                + "<table:table-cell office:value-type=\"string\"><text:p>Total " + TERM_ALPHA //$NON-NLS-1$
                + "</text:p></table:table-cell></table:table-row></table:table>" //$NON-NLS-1$
                + "<table:table table:name=\"Second\"><table:table-row>" //$NON-NLS-1$
                + "<table:table-cell office:value-type=\"string\"><text:p>" + TERM_BETA + " " + TERM_ALPHA //$NON-NLS-1$ //$NON-NLS-2$
                + "</text:p></table:table-cell></table:table-row></table:table>" //$NON-NLS-1$
                + "</office:spreadsheet>"); //$NON-NLS-1$
    }

    /** A presentation: the first term on both slides, the second term on the second. */
    static String fodp() {
        String frame = "<draw:frame svg:x=\"2cm\" svg:y=\"2cm\" svg:width=\"20cm\" svg:height=\"3cm\"><draw:text-box>"; //$NON-NLS-1$
        return document("application/vnd.oasis.opendocument.presentation", "<office:presentation>" //$NON-NLS-1$ //$NON-NLS-2$
                + "<draw:page draw:name=\"First\">" + frame + "<text:p>" + TERM_ALPHA //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + " on the first slide</text:p></draw:text-box></draw:frame></draw:page>" //$NON-NLS-1$
                + "<draw:page draw:name=\"Second\">" + frame + "<text:p>" + TERM_BETA + " and " + TERM_ALPHA //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                + " on the second slide</text:p></draw:text-box></draw:frame></draw:page>" //$NON-NLS-1$
                + "</office:presentation>"); //$NON-NLS-1$
    }

    /**
     * Gives a PPSX the content type of the main part of a slide show
     * ({@code presentationml.slideshow.main+xml}), in place.
     */
    static void makeSlideShow(Path ppsx) throws IOException {
        try (java.nio.file.FileSystem zip = java.nio.file.FileSystems.newFileSystem(ppsx, (ClassLoader) null)) {
            Path types = zip.getPath("/[Content_Types].xml"); //$NON-NLS-1$
            String text = new String(Files.readAllBytes(types), StandardCharsets.UTF_8);
            String show = text.replace("presentationml.presentation.main+xml", "presentationml.slideshow.main+xml"); //$NON-NLS-1$ //$NON-NLS-2$
            assertTrue("the PPSX of the office has the main part of a presentation: " + text, !show.equals(text));
            Files.write(types, show.getBytes(StandardCharsets.UTF_8));
        }
    }

    /**
     * A minimal ASCII DXF (R12): a header with the version, a line and a text
     * with the first term, with the group codes right-aligned and CRLF, as
     * AutoCAD writes them.
     */
    static String dxf() {
        String[] groups = { "0", "SECTION", "2", "HEADER", "9", "$ACADVER", "1", "AC1009", "0", "ENDSEC", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$
                "0", "SECTION", "2", "ENTITIES", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                "0", "LINE", "8", "0", "10", "0.0", "20", "0.0", "30", "0.0", "11", "100.0", "21", "50.0", "31", "0.0", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$ //$NON-NLS-14$ //$NON-NLS-15$ //$NON-NLS-16$
                "0", "TEXT", "8", "0", "10", "10.0", "20", "60.0", "30", "0.0", "40", "5.0", "1", TERM_ALPHA, //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$
                "0", "ENDSEC", "0", "EOF" }; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < groups.length; i += 2) {
            out.append(String.format(Locale.ROOT, "%3s", groups[i])).append("\r\n").append(groups[i + 1]).append("\r\n"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }
        return out.toString();
    }

    /**
     * A synthetic AutoCAD drawing: the version header {@code AC1015} (AutoCAD
     * 2000), which the magic of Tika types {@code image/vnd.dwg}, and zeros up
     * to 256 bytes. Not a drawing CaffViewer could open: the legs never start
     * it.
     */
    static byte[] dwg() {
        byte[] bytes = new byte[256];
        byte[] header = "AC1015".getBytes(StandardCharsets.US_ASCII); //$NON-NLS-1$
        System.arraycopy(header, 0, bytes, 0, header.length);
        return bytes;
    }

    /** A file of the parser fixtures of the source tree. */
    static Path repositoryFile(String name) {
        Path base = Path.of(System.getProperty("user.dir")).toAbsolutePath(); //$NON-NLS-1$
        while (base != null) {
            Path file = base.resolve(TEST_FILES).resolve(name);
            if (Files.isRegularFile(file)) {
                return file;
            }
            base = base.getParent();
        }
        throw new AssertionError("the parser fixture " + name + " is not in the source tree"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Processes {@code evidence} into {@code caseDir} with the release, as a
     * user of the CLI does, with the default configuration of the release and
     * a home, a temporary folder and a log of its own (as
     * {@code GoToChatTest}).
     */
    private static void process(Path installRoot, Path evidence, Path caseDir, Path work) throws Exception {
        Path temp = Files.createDirectories(work.resolve("tmp")); //$NON-NLS-1$
        Path home = Files.createDirectories(work.resolve("home")); //$NON-NLS-1$
        Path log = work.resolve("processing.log"); //$NON-NLS-1$
        String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
        Path bundled = installRoot.resolve("jre").resolve("bin").resolve(exe); //$NON-NLS-1$ //$NON-NLS-2$
        Path java = Files.isRegularFile(bundled) ? bundled : Path.of(System.getProperty("java.home"), "bin", exe); //$NON-NLS-1$ //$NON-NLS-2$
        List<String> command = List.of(java.toString(), "-splash:" + work.resolve("no-splash.png"), //$NON-NLS-1$ //$NON-NLS-2$
                "-Duser.home=" + home, "-Djava.io.tmpdir=" + temp, "-Djava.security.manager=allow", "-jar", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                installRoot.resolve("iped.jar").toString(), "-d", evidence.toString(), "-o", caseDir.toString(), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                "-log", log.toString(), "--nogui"); //$NON-NLS-1$ //$NON-NLS-2$
        ProcessBuilder builder = new ProcessBuilder(command).directory(work.toFile()).redirectErrorStream(true)
                .redirectOutput(work.resolve("processing-console.log").toFile()); //$NON-NLS-1$
        for (String variable : List.of("TMP", "TEMP", "TMPDIR")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            builder.environment().put(variable, temp.toString());
        }
        builder.environment().put("PYTHONDONTWRITEBYTECODE", "1"); //$NON-NLS-1$ //$NON-NLS-2$
        Process process = builder.start();
        List<ProcessHandle> tree = new ArrayList<>();
        boolean exited;
        long deadline = System.nanoTime() + PROCESSING_TIMEOUT.toNanos();
        while (!(exited = process.waitFor(2, TimeUnit.SECONDS)) && System.nanoTime() - deadline < 0) {
            process.descendants().forEach(tree::add);
        }
        if (!exited) {
            process.descendants().forEach(tree::add);
            process.destroyForcibly();
            tree.forEach(ProcessHandle::destroyForcibly);
            throw new AssertionError("the processing did not end in " + PROCESSING_TIMEOUT + ": " + tail(log)); //$NON-NLS-1$ //$NON-NLS-2$
        }
        for (ProcessHandle handle : tree) {
            handle.onExit().get(30, TimeUnit.SECONDS);
        }
        process.getOutputStream().close();
        assertEquals("the processing must succeed: " + tail(log), 0, process.exitValue()); //$NON-NLS-1$
        assertTrue("the processing must create the case", Files.isDirectory(caseDir.resolve(IPEDSource.MODULE_DIR))); //$NON-NLS-1$
    }

    private static String tail(Path log) {
        try {
            List<String> lines = Files.readAllLines(log, StandardCharsets.UTF_8);
            return String.join("\n", lines.subList(Math.max(0, lines.size() - 30), lines.size())); //$NON-NLS-1$
        } catch (IOException | RuntimeException e) {
            return "(no processing log: " + e + ")"; //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    static void deleteTree(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        List<Path> left = new ArrayList<>();
        try (Stream<Path> paths = Files.walk(root)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    left.add(path);
                }
            });
        } catch (IOException e) {
            LOGGER.warn("Could not delete {}", root, e); //$NON-NLS-1$
        }
        if (!left.isEmpty()) {
            LOGGER.warn("T095: {} files under {} were not deleted: {}", left.size(), root, left); //$NON-NLS-1$
        }
    }
}
