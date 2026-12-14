package iped.rcp.viewers.mail;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ResourceBundle;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.apache.commons.lang3.tuple.Pair;
import org.apache.tika.mime.MediaType;
import org.apache.tika.parser.html.HtmlEncodingDetector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.data.IItemId;
import iped.data.IItemReader;
import iped.engine.data.Item;
import iped.properties.ExtraProperties;
import iped.rcp.core.i18n.Messages;
import iped.rcp.tests.parity.UiLocale;
import iped.viewers.EmailViewer;
import iped.viewers.HtmlLinkViewer;
import iped.viewers.MsgViewer;
import iped.viewers.api.AttachmentSearcher;

/**
 * T135 (inventory VW-05, VW-18 and VW-33) — golden HTML: the pages the
 * generators of the SWT e-mail and MSG viewers write are the pages of the
 * legacy {@code EmailViewer} and {@code MsgViewer}, on a fixed set of
 * messages — the e-mails and Outlook messages of the parser fixtures
 * ({@code test_rfc822*}, {@code test_msgSample.msg},
 * {@code test_msgSampleAttach.msg}), the UTF-8 cases of upstream #2908/#2916
 * (bodies and headers in UTF-8 labeled as windows-1252 or ISO-8859-1 or not
 * labeled, real Latin-1, a multi-byte character across the 1 MiB look-ahead),
 * inline {@code cid:} images, appended image and text attachments, RFC 2231
 * names, an attached e-mail, an Outlook for Mac message, a partial
 * {@code .emlx} whose empty attachments are found through
 * {@code LINKED_ITEMS} (by name, by name without the extension, not found)
 * and an Outlook message that cannot be read.
 *
 * <p>
 * The legacy generators are the legacy code itself: {@code loadFile} of an
 * instance made without its constructor (which builds a {@code JFXPanel} and
 * starts JavaFX), up to its hand-over to the JavaFX engine, which has no
 * toolkit here and refuses it. The fields the legacy constructors would have
 * set are set by reflection ({@code MsgViewer.java:61-68}, copied). The only
 * difference allowed is the one of the port: the URL of the parts in the page
 * (the legacy {@code file:} URI of a temporary file, here the URL of the
 * part linker) — the legacy page has each URI replaced by the URL of its part
 * before the comparison. The parts themselves (names and bytes, the items of
 * a partial {@code .emlx}) are the legacy ones too. Both run in the language
 * of the legacy catalog of the viewers, loaded once per JVM.
 */
class MailHtmlGoldenTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(MailHtmlGoldenTest.class);

    /** The parser fixtures (the system property of the module, else the source tree). */
    private static final String FIXTURES_PROP = "iped.rcp.test.parser.fixtures";
    private static final String TEST_FILES = "iped-parsers/iped-parsers-impl/src/test/resources/test-files";

    private static final String PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="; //$NON-NLS-1$
    private static final String CRLF = "\r\n"; //$NON-NLS-1$

    @TempDir
    Path tmp;

    // ------------------------------------------------------------------
    // golden pages

    @Test
    void theEmailPagesAreTheLegacyPages() throws Throwable {
        inTheLanguageOfTheLegacyCatalog(() -> {
            List<Fixture> fixtures = emailFixtures();
            int parts = 0;
            for (Fixture fixture : fixtures) {
                parts += compareEmail(fixture);
            }
            LOGGER.info("T135 golden e-mail pages: {} messages, {} parts, the pages and parts of the legacy viewer", //$NON-NLS-1$
                    fixtures.size(), parts);
        });
    }

    @Test
    void theMsgPagesAreTheLegacyPages() throws Throwable {
        inTheLanguageOfTheLegacyCatalog(() -> {
            List<Fixture> fixtures = msgFixtures();
            int parts = 0;
            for (Fixture fixture : fixtures) {
                parts += compareMsg(fixture);
            }
            LOGGER.info("T135 golden MSG pages: {} messages, {} parts, the pages and parts of the legacy viewer", //$NON-NLS-1$
                    fixtures.size(), parts);
        });
    }

    @Test
    void aPartialEmlxLinksItsEmptyAttachmentsToTheItemsOfTheCase() throws Throwable {
        inTheLanguageOfTheLegacyCatalog(() -> {
            Fixture partial = partialEmlx();
            compareEmail(partial);
            GeneratedMail mail = EmailHtmlGenerator.generate(partial.item(), partial.lookup(), i -> "iped-att:" + i, //$NON-NLS-1$
                    tmp.toFile(), () -> false);
            try {
                String html = Files.readString(mail.html().toPath(), StandardCharsets.UTF_8);
                assertTrue(html.contains("onclick=\"app.open(true,'hash:1111')\">photo.jpg</a>"), html);
                assertTrue(html.contains("onclick=\"app.open(true,'hash:2222')\">report</a>"), "found without the extension: " + html);
                assertTrue(html.contains("missing.txt <em>" + Messages.getString(EmailHtmlGenerator.VIEWER_BUNDLE, "EmailViewer.NotFound")), html);
                assertTrue(html.contains("onclick=\"app.open(false,3)\">notes.txt</a>"), "a part with bytes opens by index: " + html);
                GeneratedMail.Part photo = mail.parts().get(0);
                assertSame(partial.linked().get(0), photo.item(), "the inline image is served from the item found");
                assertSame(photo.item(), photo.content());
                assertTrue(html.contains("<img src=\"iped-att:0\">"), "the cid of the photo points to its part: " + html);
            } finally {
                mail.release();
            }
        });
    }

    // ------------------------------------------------------------------
    // rules

    @Test
    void theViewersTakeTheTypesOfTheLegacyViewers() throws Exception {
        EmailViewer email = allocate(EmailViewer.class);
        MsgViewer msg = allocate(MsgViewer.class);
        EmailContentViewer emailViewer = new EmailContentViewer();
        MsgContentViewer msgViewer = new MsgContentViewer();
        List<String> types = List.of("message/rfc822", "message/x-emlx", "message/x-rfc822-mac",
                "message/rfc822-partial", "message/x-emlx-partial", "application/vnd.ms-outlook", "text/html",
                "application/xhtml+xml", "text/plain", "MESSAGE/RFC822", "message/rfc822; charset=UTF-8",
                "application/vnd.ms-outlook-pst", "application/pdf");
        for (String type : types) {
            assertEquals(email.isSupportedType(type), emailViewer.supports(type), type);
            assertEquals(msg.isSupportedType(type), msgViewer.supports(type), type);
        }
        assertFalse(emailViewer.supports(null));
        assertFalse(msgViewer.supports(null));
    }

    @Test
    void aCanceledGenerationStopsAndLeavesNoFile() throws Exception {
        Path dir = Files.createDirectories(tmp.resolve("canceled"));
        Fixture big = utf8AcrossTheLookAhead();
        AtomicInteger reads = new AtomicInteger();
        assertThrows(CancellationException.class, () -> EmailHtmlGenerator.generate(big.item(), q -> List.of(),
                i -> "iped-att:" + i, dir.toFile(), () -> reads.incrementAndGet() > 3)); //$NON-NLS-1$
        try (Stream<Path> left = Files.list(dir)) {
            assertEquals(List.of(), left.toList(), "a canceled e-mail leaves no temporary file");
        }
        Path msgDir = Files.createDirectories(tmp.resolve("canceled-msg"));
        File attach = fixtureFile("test_msgSampleAttach.msg");
        assertThrows(CancellationException.class,
                () -> MsgHtmlGenerator.generate(attach, i -> "iped-att:" + i, msgDir.toFile(), () -> true)); //$NON-NLS-1$
        try (Stream<Path> left = Files.list(msgDir)) {
            assertEquals(List.of(), left.toList(), "a canceled message leaves no temporary file");
        }
    }

    @Test
    void releaseDeletesTheTemporaryFilesOfAPage() throws Throwable {
        inTheLanguageOfTheLegacyCatalog(() -> {
            Path dir = Files.createDirectories(tmp.resolve("release"));
            Fixture multipart = multipartWithCid();
            GeneratedMail mail = EmailHtmlGenerator.generate(multipart.item(), q -> List.of(), i -> "iped-att:" + i, //$NON-NLS-1$
                    dir.toFile(), () -> false);
            assertNotNull(mail.html());
            assertTrue(mail.parts().size() >= 4, "the parts of the fixture: " + mail.parts());
            try (Stream<Path> made = Files.list(dir)) {
                assertTrue(made.count() > mail.parts().size(), "the page and its parts are in the folder given");
            }
            mail.release();
            assertTrue(mail.isReleased());
            try (Stream<Path> left = Files.list(dir)) {
                assertEquals(List.of(), left.toList(), "release deletes the page and its parts");
            }
            mail.release(); // once
        });
    }

    @Test
    void thePartsAreServedWithAPlainMediaTypeOnly() {
        File none = new File("x"); //$NON-NLS-1$
        assertEquals("image/png", AbstractMailViewer.servedType(new GeneratedMail.Part("a.png", "image/png", "windows-1252", none, null)));
        assertEquals("text/plain; charset=UTF-8",
                AbstractMailViewer.servedType(new GeneratedMail.Part("a.txt", "text/plain", "UTF-8", none, null)));
        assertEquals("text/html", AbstractMailViewer.servedType(new GeneratedMail.Part("a.htm", "text/html", null, none, null)));
        assertEquals("application/octet-stream",
                AbstractMailViewer.servedType(new GeneratedMail.Part("a", "image/png\r\nX-Evil: 1", null, none, null)));
        assertEquals("application/octet-stream", AbstractMailViewer.servedType(new GeneratedMail.Part("a", null, null, none, null)));
        assertEquals("text/plain", AbstractMailViewer.servedType(new GeneratedMail.Part("a", "text/plain", "bad;charset", none, null)));
    }

    @Test
    void theIndexOfALinkIsANumberOrItsText() {
        assertEquals(3, EmailContentViewer.indexOf(3.0d));
        assertEquals(0, EmailContentViewer.indexOf(Integer.valueOf(0)));
        assertEquals(7, EmailContentViewer.indexOf("7"));
        assertEquals(-1, EmailContentViewer.indexOf(1.5d));
        assertEquals(-1, EmailContentViewer.indexOf(-2d));
        assertEquals(-1, EmailContentViewer.indexOf("hash:1"));
        assertEquals(-1, EmailContentViewer.indexOf(null));
    }

    // ------------------------------------------------------------------
    // comparison

    /** Compares the e-mail page and parts of the port with the legacy ones; the number of parts. */
    private int compareEmail(Fixture fixture) throws Exception {
        Legacy legacy = legacyEmail(fixture);
        Path dir = Files.createDirectories(tmp.resolve("port-" + fixture.slug()));
        GeneratedMail mail = EmailHtmlGenerator.generate(fixture.item(), fixture.lookup(), i -> "iped-att:" + i, //$NON-NLS-1$
                dir.toFile(), () -> false);
        try {
            assertNotNull(mail.html(), fixture.name() + ": the port wrote a page");
            String port = Files.readString(mail.html().toPath(), StandardCharsets.UTF_8);
            assertEquals(legacy.html(), port, fixture.name() + ": the page of the legacy e-mail viewer");
            assertTrue(port.contains("<div class=\"ipedtheme\">"), fixture.name() + ": the header block of the theme");
            assertParts(fixture, legacy, mail);
            LOGGER.info("T135 golden e-mail {}: {} bytes, {} parts", fixture.name(), port.length(), mail.parts().size()); //$NON-NLS-1$
            return mail.parts().size();
        } finally {
            mail.release();
        }
    }

    /** Compares the MSG page and parts of the port with the legacy ones; the number of parts. */
    private int compareMsg(Fixture fixture) throws Exception {
        Legacy legacy = legacyMsg(fixture);
        Path dir = Files.createDirectories(tmp.resolve("port-" + fixture.slug()));
        GeneratedMail mail = MsgHtmlGenerator.generate(fixture.item().getTempFile(), i -> "iped-att:" + i, //$NON-NLS-1$
                dir.toFile(), () -> false);
        try {
            assertNotNull(mail.html(), fixture.name() + ": the port wrote a page");
            String port = Files.readString(mail.html().toPath(), StandardCharsets.UTF_8);
            assertEquals(legacy.html(), port, fixture.name() + ": the page of the legacy MSG viewer");
            assertParts(fixture, legacy, mail);
            LOGGER.info("T135 golden MSG {}: {} bytes, {} parts", fixture.name(), port.length(), mail.parts().size()); //$NON-NLS-1$
            return mail.parts().size();
        } finally {
            mail.release();
        }
    }

    private static void assertParts(Fixture fixture, Legacy legacy, GeneratedMail mail) throws IOException {
        assertEquals(legacy.parts().size(), mail.parts().size(), fixture.name() + ": the parts of the legacy viewer");
        for (int i = 0; i < legacy.parts().size(); i++) {
            LegacyPart expected = legacy.parts().get(i);
            GeneratedMail.Part part = mail.parts().get(i);
            assertEquals(expected.name(), part.name(), fixture.name() + ": the name of part " + i);
            assertArrayEquals(expected.bytes(), Files.readAllBytes(part.file().toPath()),
                    fixture.name() + ": the bytes of part " + i + " (" + part.name() + ")");
            assertSame(expected.item(), part.item(), fixture.name() + ": the item of part " + i);
            if (expected.mediaType() != null) {
                assertEquals(expected.mediaType(), part.mediaType(), fixture.name() + ": the type of part " + i);
            }
        }
    }

    // ------------------------------------------------------------------
    // the legacy generators

    /** What a legacy viewer generated: the page, with the URIs of its parts replaced, and the parts. */
    private record Legacy(String html, List<LegacyPart> parts) {
    }

    private record LegacyPart(String name, String mediaType, byte[] bytes, IItemReader item) {
    }

    /**
     * The legacy {@code EmailViewer.loadFile} on an instance made without its
     * constructor, up to the hand-over of its page to JavaFX.
     */
    private static Legacy legacyEmail(Fixture fixture) throws Exception {
        EmailViewer viewer = allocate(EmailViewer.class);
        set(HtmlLinkViewer.class, viewer, "attachSearcher", new LegacySearcher(fixture.lookup())); //$NON-NLS-1$
        handOverRefused(() -> viewer.loadFile(fixture.item(), Set.of()));
        Object mch = get(EmailViewer.class, viewer, "mch"); //$NON-NLS-1$
        try {
            File preview = (File) get(mch.getClass(), mch, "previewFile"); //$NON-NLS-1$
            assertNotNull(preview, fixture.name() + ": the legacy viewer wrote a page");
            String html = Files.readString(preview.toPath(), StandardCharsets.UTF_8);
            Map<?, ?> attachments = (Map<?, ?>) get(mch.getClass(), mch, "attachments"); //$NON-NLS-1$
            Map<String, String> uris = new LinkedHashMap<>();
            List<LegacyPart> parts = new ArrayList<>();
            int index = 0;
            for (Object info : attachments.values()) {
                File file = (File) get(info.getClass(), info, "tmpFile"); //$NON-NLS-1$
                IItemReader item = (IItemReader) get(info.getClass(), info, "item"); //$NON-NLS-1$
                uris.put(file.toURI().toString(), "iped-att:" + index); //$NON-NLS-1$
                if (item != null) {
                    uris.put(item.getTempFile().toURI().toString(), "iped-att:" + index); //$NON-NLS-1$
                }
                parts.add(new LegacyPart((String) get(info.getClass(), info, "name"), //$NON-NLS-1$
                        (String) get(info.getClass(), info, "mime"), Files.readAllBytes(file.toPath()), item)); //$NON-NLS-1$
                index++;
            }
            return new Legacy(replaceUris(html, uris), parts);
        } finally {
            Method delete = mch.getClass().getDeclaredMethod("deleteFiles"); //$NON-NLS-1$
            delete.setAccessible(true);
            delete.invoke(mch);
        }
    }

    /**
     * The legacy {@code MsgViewer.loadFile} on an instance made without its
     * constructor, with the fields of its initializers set
     * ({@code MsgViewer.java:61-68}), up to the hand-over of its page to JavaFX.
     */
    private static Legacy legacyMsg(Fixture fixture) throws Exception {
        MsgViewer viewer = allocate(MsgViewer.class);
        set(MsgViewer.class, viewer, "detector", new HtmlEncodingDetector()); //$NON-NLS-1$
        set(MsgViewer.class, viewer, "win1252", Charset.forName("windows-1252")); //$NON-NLS-1$ //$NON-NLS-2$
        set(MsgViewer.class, viewer, "emaillPattern", //$NON-NLS-1$
                Pattern.compile("<?([0-9a-zA-Z\\+\\.\\_\\%\\-\\#\\!]+\\@[a-zA-Z0-9.-]+)>?")); //$NON-NLS-1$
        set(MsgViewer.class, viewer, "imageExts", new TreeSet<>(List.of(".jpg", ".jpeg", ".png", ".bmp", ".gif"))); //$NON-NLS-1$
        set(MsgViewer.class, viewer, "attachs", new ArrayList<Pair<File, String>>()); //$NON-NLS-1$
        set(MsgViewer.class, viewer, "dateFormat", //$NON-NLS-1$
                new SimpleDateFormat(iped.viewers.localization.Messages.getString("EmailViewer.DateFormat"))); //$NON-NLS-1$
        handOverRefused(() -> viewer.loadFile(fixture.item(), Set.of()));
        File page = (File) get(MsgViewer.class, viewer, "tmpFile"); //$NON-NLS-1$
        @SuppressWarnings("unchecked")
        List<Pair<File, String>> attachs = (List<Pair<File, String>>) get(MsgViewer.class, viewer, "attachs"); //$NON-NLS-1$
        try {
            assertNotNull(page, fixture.name() + ": the legacy viewer wrote a page");
            String html = Files.readString(page.toPath(), StandardCharsets.UTF_8);
            Map<String, String> uris = new LinkedHashMap<>();
            List<LegacyPart> parts = new ArrayList<>();
            for (int i = 0; i < attachs.size(); i++) {
                File file = attachs.get(i).getLeft();
                uris.put(file.toURI().toString(), "iped-att:" + i); //$NON-NLS-1$
                parts.add(new LegacyPart(attachs.get(i).getRight(), null, Files.readAllBytes(file.toPath()), null));
            }
            return new Legacy(replaceUris(html, uris), parts);
        } finally {
            for (Pair<File, String> pair : attachs) {
                Files.deleteIfExists(pair.getLeft().toPath());
            }
            if (page != null) {
                Files.deleteIfExists(page.toPath());
            }
        }
    }

    /** {@code html} with each URI of {@code uris} replaced by its URL, the longest first. */
    private static String replaceUris(String html, Map<String, String> uris) {
        List<String> keys = new ArrayList<>(uris.keySet());
        keys.sort(Comparator.comparingInt(String::length).reversed());
        String result = html;
        for (String uri : keys) {
            result = result.replace(uri, uris.get(uri));
        }
        return result;
    }

    /**
     * Runs a legacy {@code loadFile}: its last step hands the page to the
     * JavaFX engine ({@code Platform.runLater}), which has no toolkit in this
     * JVM and refuses it; the page is written by then.
     */
    private static void handOverRefused(Runnable load) {
        try {
            load.run();
        } catch (IllegalStateException | LinkageError e) {
            // Platform.runLater without a JavaFX toolkit: the page is ready
        }
    }

    /** The searcher of the legacy viewer over the lookup of the fixture. */
    private static final class LegacySearcher implements AttachmentSearcher {

        private final EmailHtmlGenerator.ItemLookup lookup;

        LegacySearcher(EmailHtmlGenerator.ItemLookup lookup) {
            this.lookup = lookup;
        }

        @Override
        public File getTmpFile(String luceneQuery) {
            return null;
        }

        @Override
        public IItem getItem(String luceneQuery) {
            List<IItem> items = getItems(luceneQuery);
            return items.isEmpty() ? null : items.get(0);
        }

        @Override
        public List<IItem> getItems(String luceneQuery) {
            return new ArrayList<>(lookup.getItems(luceneQuery));
        }

        @Override
        public void checkItem(String luceneQuery, boolean checked) {
        }

        @Override
        public boolean isChecked(String hash) {
            return false;
        }

        @Override
        public String getHash(IItemId itemId) {
            return null;
        }

        @Override
        public void updateSelectionCache() {
        }

        @Override
        public String escapeQuery(String query) {
            return query;
        }
    }

    /**
     * Runs {@code check} with the UI in the language of the legacy catalog of
     * the viewers ({@code iped.viewers.localization.Messages} loads it once
     * per JVM, in the language of that moment): both generators then write
     * the same texts and the same dates.
     */
    private static void inTheLanguageOfTheLegacyCatalog(org.junit.jupiter.api.function.Executable check)
            throws Throwable {
        iped.viewers.localization.Messages.getString("EmailViewer.Subject"); //$NON-NLS-1$
        Field field = iped.viewers.localization.Messages.class.getDeclaredField("RESOURCE_BUNDLE"); //$NON-NLS-1$
        field.setAccessible(true);
        ResourceBundle legacy = (ResourceBundle) field.get(null);
        Locale locale = legacy.getLocale();
        if (locale == null || locale.getLanguage().isEmpty()) {
            locale = Locale.ENGLISH; // the root catalog
        }
        UiLocale.run(locale, () -> {
            for (String key : List.of("EmailViewer.Subject", "EmailViewer.From", "EmailViewer.To", "EmailViewer.Cc", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                    "EmailViewer.Bcc", "EmailViewer.Date", "EmailViewer.DateFormat", "EmailViewer.Attachments", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                    "EmailViewer.UnNamed", "EmailViewer.NotFound", "EmailViewer.AttachedEmail", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    "EmailViewer.EmbeddedMessage", "MsgViewer.OpenError")) { //$NON-NLS-1$ //$NON-NLS-2$
                assertEquals(iped.viewers.localization.Messages.getString(key),
                        Messages.getString(EmailHtmlGenerator.VIEWER_BUNDLE, key), "the legacy text of " + key);
            }
            check.execute();
        });
    }

    // ------------------------------------------------------------------
    // fixtures

    /** A message of the fixed set: the item shown and the items of the case its links find. */
    private record Fixture(String name, Item item, List<IItem> linked) {

        String slug() {
            return name.replaceAll("[^A-Za-z0-9]+", "-"); //$NON-NLS-1$ //$NON-NLS-2$
        }

        EmailHtmlGenerator.ItemLookup lookup() {
            return query -> new ArrayList<>(linked);
        }
    }

    private List<Fixture> emailFixtures() throws IOException {
        List<Fixture> fixtures = new ArrayList<>();
        for (String name : List.of("test_rfc822", "test_rfc822Base64", "test_rfc822I18NHeaders", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                "test_rfc822LimitedHeaders", "test_rfc822Multipart", "test_rfc822OddFrom", "test_rfc822Quoted")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            fixtures.add(new Fixture(name, item(copyOf(name), name, "message/rfc822"), List.of())); //$NON-NLS-1$
        }
        fixtures.add(utf8LabeledWindows1252());
        fixtures.add(utf8Unlabeled());
        fixtures.add(realLatin1());
        fixtures.add(utf8AcrossTheLookAhead());
        fixtures.add(multipartWithCid());
        fixtures.add(outlookForMac());
        fixtures.add(partialEmlx());
        return fixtures;
    }

    /**
     * The Outlook messages, copied to a folder of the build ({@code target/})
     * instead of the temporary folder of the test: the legacy {@code MsgViewer}
     * never closes the {@code MAPIMessage} it opens, so the copies it read stay
     * open until the JVM collects them (the next {@code clean} deletes them).
     */
    private List<Fixture> msgFixtures() throws IOException {
        Path dir = Files.createDirectories(Path.of(System.getProperty("user.dir"), "target", "t135-msg-fixtures")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        Path run = Files.createTempDirectory(dir, "run"); //$NON-NLS-1$
        List<Fixture> fixtures = new ArrayList<>();
        for (String name : List.of("test_msgSample.msg", "test_msgSampleAttach.msg")) { //$NON-NLS-1$ //$NON-NLS-2$
            Path copy = run.resolve(name);
            Files.copy(fixtureFile(name).toPath(), copy);
            fixtures.add(new Fixture(name, item(copy, name, "application/vnd.ms-outlook"), List.of())); //$NON-NLS-1$
        }
        Path corrupt = run.resolve("corrupt.msg"); //$NON-NLS-1$
        Files.write(corrupt, "not an Outlook message".getBytes(StandardCharsets.US_ASCII)); //$NON-NLS-1$
        fixtures.add(new Fixture("corrupt.msg", item(corrupt, "corrupt.msg", "application/vnd.ms-outlook"), List.of())); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        return fixtures;
    }

    /** #2916: a plain text body in UTF-8 labeled windows-1252, with UTF-8 bytes in the subject. */
    private Fixture utf8LabeledWindows1252() throws IOException {
        byte[] message = concat(ascii("From: =?UTF-8?Q?Jos=C3=A9_Silva?= <jose@example.com>" + CRLF //$NON-NLS-1$
                + "To: Maria <maria@example.com>" + CRLF + "Subject: "), utf8("Relatório de ação"), //$NON-NLS-1$ //$NON-NLS-2$
                ascii(CRLF + "Date: Mon, 7 Dec 2026 10:00:00 -0300" + CRLF + "MIME-Version: 1.0" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                        + "Content-Type: text/plain; charset=windows-1252" + CRLF //$NON-NLS-1$
                        + "Content-Transfer-Encoding: 8bit" + CRLF + CRLF), //$NON-NLS-1$
                utf8("Olá, evidência & ação <iped> em UTF-8 rotulado como windows-1252." + CRLF + "Segunda linha: ÇÃÕ €" + CRLF)); //$NON-NLS-1$ //$NON-NLS-2$
        return message("utf8-labeled-windows-1252.eml", message); //$NON-NLS-1$
    }

    /** #2916: an HTML body without a charset (us-ascii, read as windows-1252) in UTF-8. */
    private Fixture utf8Unlabeled() throws IOException {
        byte[] message = concat(ascii("From: ana@example.com" + CRLF + "To: bob@example.com" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "Subject: =?ISO-8859-1?Q?Relat=F3rio_sem_r=F3tulo?=" + CRLF + "MIME-Version: 1.0" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "Content-Type: text/html" + CRLF + "Content-Transfer-Encoding: 8bit" + CRLF + CRLF), //$NON-NLS-1$ //$NON-NLS-2$
                utf8("<html><body><p>Corpo HTML sem rótulo: São Paulo, coração, iped.</p></body></html>" + CRLF)); //$NON-NLS-1$
        return message("utf8-unlabeled.eml", message); //$NON-NLS-1$
    }

    /** A body in real ISO-8859-1 (not valid UTF-8): it stays in Latin-1. */
    private Fixture realLatin1() throws IOException {
        byte[] message = concat(ascii("From: carla@example.com" + CRLF + "To: dora@example.com" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "Subject: Latin-1" + CRLF + "MIME-Version: 1.0" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "Content-Type: text/plain; charset=ISO-8859-1" + CRLF + "Content-Transfer-Encoding: 8bit" + CRLF + CRLF), //$NON-NLS-1$ //$NON-NLS-2$
                "Acentuação em Latin-1: áéíóú çãõ iped".getBytes(StandardCharsets.ISO_8859_1), //$NON-NLS-1$
                ascii(CRLF));
        return message("latin1.eml", message); //$NON-NLS-1$
    }

    /** #2916: a body labeled windows-1252 whose first MiB ends in the middle of a UTF-8 character. */
    private Fixture utf8AcrossTheLookAhead() throws IOException {
        byte[] header = ascii("From: eva@example.com" + CRLF + "Subject: Grande" + CRLF + "MIME-Version: 1.0" + CRLF //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + "Content-Type: text/plain; charset=windows-1252" + CRLF + "Content-Transfer-Encoding: 8bit" + CRLF + CRLF); //$NON-NLS-1$ //$NON-NLS-2$
        int lookAhead = 1 << 20;
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        byte[] line = ascii("iped evidence line of the large body abcdefghijklmnopqrstuvwxyz" + CRLF); //$NON-NLS-1$
        while (body.size() + line.length < lookAhead - 1) {
            body.write(line);
        }
        while (body.size() < lookAhead - 1) {
            body.write('x');
        }
        body.write(utf8("é depois do limite, ação")); // the 2 bytes of é straddle the look-ahead //$NON-NLS-1$
        body.write(ascii(CRLF));
        return message("utf8-across-the-look-ahead.eml", concat(header, body.toByteArray())); //$NON-NLS-1$
    }

    /**
     * Alternative parts (text, and HTML in a related part with a {@code cid:}
     * image), a loose image, a text attachment with an RFC 2231 name, a binary
     * attachment with an RFC 2231 name in two fragments and an attached e-mail.
     */
    private Fixture multipartWithCid() throws IOException {
        String png = PNG;
        byte[] message = concat(ascii("From: Ana <ana@example.com>" + CRLF //$NON-NLS-1$
                + "To: Bob <bob@example.com>, =?ISO-8859-1?Q?Jo=E3o?= <joao@example.com>" + CRLF //$NON-NLS-1$
                + "Cc: carol@example.com" + CRLF + "Bcc: dan@example.com" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "Subject: =?UTF-8?B?" + Base64.getEncoder().encodeToString(utf8("Evidência com anexos iped")) + "?=" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "Date: Tue, 8 Dec 2026 09:30:00 +0000" + CRLF + "MIME-Version: 1.0" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "Content-Type: multipart/mixed; boundary=\"MIX\"" + CRLF + CRLF //$NON-NLS-1$
                + "--MIX" + CRLF + "Content-Type: multipart/alternative; boundary=\"ALT\"" + CRLF + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "--ALT" + CRLF + "Content-Type: text/plain; charset=utf-8" + CRLF + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "Plain alternative of the iped body." + CRLF //$NON-NLS-1$
                + "--ALT" + CRLF + "Content-Type: multipart/related; boundary=\"REL\"" + CRLF + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "--REL" + CRLF + "Content-Type: text/html; charset=utf-8" + CRLF + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "<html><body><p>HTML iped body <img src=\"cid:img1@iped\" alt=\"inline\"></p></body></html>" + CRLF //$NON-NLS-1$
                + "--REL" + CRLF + "Content-Type: image/png" + CRLF + "Content-ID: <img1@iped>" + CRLF //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + "Content-Transfer-Encoding: base64" + CRLF + CRLF + png + CRLF //$NON-NLS-1$
                + "--REL--" + CRLF + "--ALT--" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "--MIX" + CRLF + "Content-Type: image/png; name=\"loose.png\"" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "Content-Disposition: attachment; filename=\"loose.png\"" + CRLF //$NON-NLS-1$
                + "Content-Transfer-Encoding: base64" + CRLF + CRLF + png + CRLF //$NON-NLS-1$
                + "--MIX" + CRLF + "Content-Type: text/plain; charset=windows-1252" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "Content-Disposition: attachment; filename*=utf-8''rel%C3%A1t%C3%B3rio.txt" + CRLF //$NON-NLS-1$
                + "Content-Transfer-Encoding: 8bit" + CRLF + CRLF), //$NON-NLS-1$
                utf8("Anexo de texto em UTF-8: evidência <b>iped</b>" + CRLF + "linha 2" + CRLF), //$NON-NLS-1$ //$NON-NLS-2$
                ascii("--MIX" + CRLF + "Content-Type: application/octet-stream" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                        + "Content-Disposition: attachment; filename*0*=utf-8''par; filename*1*=t%C3%A9.bin" + CRLF //$NON-NLS-1$
                        + "Content-Transfer-Encoding: base64" + CRLF + CRLF //$NON-NLS-1$
                        + Base64.getEncoder().encodeToString(new byte[] { 0, 1, 2, 3, (byte) 0xFF, (byte) 0xFE }) + CRLF
                        + "--MIX" + CRLF + "Content-Type: message/rfc822" + CRLF + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                        + "From: inner@example.com" + CRLF + "Subject: inner message" + CRLF + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                        + "Inner body." + CRLF + "--MIX--" + CRLF)); //$NON-NLS-1$ //$NON-NLS-2$
        return message("multipart-cid.eml", message); //$NON-NLS-1$
    }

    /** An Outlook for Mac message (CR line endings, parts typed by detection). */
    private Fixture outlookForMac() throws IOException {
        String cr = "\r"; //$NON-NLS-1$
        byte[] message = ascii("From: mac@example.com" + cr + "To: pc@example.com" + cr + "Subject: Outlook for Mac" + cr //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + "Date: Wed, 9 Dec 2026 11:00:00 +0000" + cr + "MIME-Version: 1.0" + cr //$NON-NLS-1$ //$NON-NLS-2$
                + "Content-Type: multipart/alternative; boundary=\"MAC\"" + cr + cr //$NON-NLS-1$
                + "--MAC" + cr + "Content-Type: text/plain" + cr + cr + "Plain mac iped body." + cr //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + "--MAC" + cr + "Content-Type: text/html" + cr + cr //$NON-NLS-1$ //$NON-NLS-2$
                + "<html><body><p>HTML mac iped body</p></body></html>" + cr + "--MAC--" + cr); //$NON-NLS-1$ //$NON-NLS-2$
        Path file = tmp.resolve("outlook-mac.eml"); //$NON-NLS-1$
        Files.write(file, message);
        return new Fixture("outlook-mac", item(file, "outlook-mac.eml", "message/x-rfc822-mac"), List.of()); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /**
     * A partial {@code .emlx}: an inline image and two attachments without
     * bytes, found in the case by name and by name without the extension, one
     * not found, and a text attachment with bytes.
     */
    private Fixture partialEmlx() throws IOException {
        String png = PNG;
        String body = "From: partial@example.com" + CRLF + "Subject: Partial emlx" + CRLF + "MIME-Version: 1.0" + CRLF //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + "Content-Type: multipart/mixed; boundary=\"P\"" + CRLF + CRLF //$NON-NLS-1$
                + "--P" + CRLF + "Content-Type: text/html; charset=utf-8" + CRLF + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "<p>partial iped <img src=\"cid:photo1\"></p>" + CRLF //$NON-NLS-1$
                + "--P" + CRLF + "Content-Type: image/jpeg; name=\"photo.jpg\"" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "Content-Disposition: inline; filename=\"photo.jpg\"" + CRLF + "Content-ID: <photo1>" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "Content-Transfer-Encoding: base64" + CRLF + CRLF + CRLF //$NON-NLS-1$
                + "--P" + CRLF + "Content-Type: application/pdf; name=\"report\"" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "Content-Disposition: attachment; filename=\"report\"" + CRLF + CRLF + CRLF //$NON-NLS-1$
                + "--P" + CRLF + "Content-Type: text/plain; name=\"missing.txt\"" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "Content-Disposition: attachment; filename=\"missing.txt\"" + CRLF + CRLF + CRLF //$NON-NLS-1$
                + "--P" + CRLF + "Content-Type: text/plain; name=\"notes.txt\"" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "Content-Disposition: attachment; filename=\"notes.txt\"" + CRLF + CRLF //$NON-NLS-1$
                + "some notes of the partial message" + CRLF + "--P--" + CRLF; //$NON-NLS-1$ //$NON-NLS-2$
        byte[] message = ascii(ascii(body).length + "\n" + body); //$NON-NLS-1$
        Path file = tmp.resolve("123.partial.emlx"); //$NON-NLS-1$
        Files.write(file, message);
        Item partial = item(file, "123.partial.emlx", "message/x-emlx-partial"); //$NON-NLS-1$ //$NON-NLS-2$
        partial.getMetadata().add(ExtraProperties.LINKED_ITEMS, "id:10"); //$NON-NLS-1$
        partial.getMetadata().add(ExtraProperties.LINKED_ITEMS, "id:11"); //$NON-NLS-1$
        Path linkedDir = Files.createDirectories(tmp.resolve("linked")); //$NON-NLS-1$
        Path photoFile = linkedDir.resolve("photo.jpg"); //$NON-NLS-1$
        Files.write(photoFile, Base64.getDecoder().decode(png));
        Item photo = item(photoFile, "photo.jpg:DECOMP", "image/png"); //$NON-NLS-1$ //$NON-NLS-2$
        photo.setHash("1111"); //$NON-NLS-1$
        Path reportFile = linkedDir.resolve("report.pdf"); //$NON-NLS-1$
        Files.write(reportFile, ascii("%PDF-1.4 report")); //$NON-NLS-1$
        Item report = item(reportFile, "report.pdf", "application/pdf"); //$NON-NLS-1$ //$NON-NLS-2$
        report.setHash("2222"); //$NON-NLS-1$
        return new Fixture("partial-emlx", partial, List.of(photo, report)); //$NON-NLS-1$
    }

    private Fixture message(String name, byte[] bytes) throws IOException {
        Path file = tmp.resolve(name);
        Files.write(file, bytes);
        return new Fixture(name, item(file, name, "message/rfc822"), List.of()); //$NON-NLS-1$
    }

    /** An item of the engine over {@code file}, with a name and a media type. */
    private static Item item(Path file, String name, String mediaType) {
        Item item = new Item();
        item.setName(name);
        item.setTempFile(file.toFile());
        item.setMediaType(MediaType.parse(mediaType));
        return item;
    }

    /** A copy of a parser fixture in the temporary folder of the test. */
    private Path copyOf(String name) throws IOException {
        Path copy = tmp.resolve(name);
        Files.copy(fixtureFile(name).toPath(), copy);
        return copy;
    }

    private static File fixtureFile(String name) throws IOException {
        String dir = System.getProperty(FIXTURES_PROP);
        Path base = dir == null || dir.isBlank() ? null : Path.of(dir);
        if (base == null || !Files.isDirectory(base)) {
            Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath(); //$NON-NLS-1$
            while (root != null && !Files.isDirectory(root.resolve(TEST_FILES))) {
                root = root.getParent();
            }
            if (root == null) {
                throw new IOException("parser fixtures not found from " + System.getProperty("user.dir")); //$NON-NLS-1$ //$NON-NLS-2$
            }
            base = root.resolve(TEST_FILES);
        }
        File file = base.resolve(name).toFile();
        if (!file.isFile()) {
            throw new IOException("parser fixture not found: " + file); //$NON-NLS-1$
        }
        return file;
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] concat(byte[]... arrays) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] array : arrays) {
            out.writeBytes(array);
        }
        return out.toByteArray();
    }

    // ------------------------------------------------------------------
    // reflection

    @SuppressWarnings("unchecked")
    static <T> T allocate(Class<T> type) throws ReflectiveOperationException {
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe", true, ClassLoader.getPlatformClassLoader()); //$NON-NLS-1$
        Field field = unsafeClass.getDeclaredField("theUnsafe"); //$NON-NLS-1$
        field.setAccessible(true);
        Object unsafe = field.get(null);
        return (T) unsafeClass.getMethod("allocateInstance", Class.class).invoke(unsafe, type); //$NON-NLS-1$
    }

    private static void set(Class<?> owner, Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Object get(Class<?> owner, Object target, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }
}
