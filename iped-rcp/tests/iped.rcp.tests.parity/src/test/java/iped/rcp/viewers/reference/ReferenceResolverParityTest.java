package iped.rcp.viewers.reference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ResourceBundle;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.JLabel;
import javax.swing.SwingUtilities;

import org.apache.tika.Tika;
import org.apache.tika.mime.MediaType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.data.Item;
import iped.engine.search.QueryBuilder;
import iped.io.IStreamSource;
import iped.parsers.ares.AresParser;
import iped.parsers.discord.DiscordParser;
import iped.parsers.emule.KnownMetParser;
import iped.parsers.emule.PartMetParser;
import iped.parsers.mail.win10.Win10MailParser;
import iped.parsers.shareaza.ShareazaLibraryDatParser;
import iped.parsers.skype.SkypeParser;
import iped.parsers.telegram.TelegramParser;
import iped.parsers.threema.ThreemaParser;
import iped.parsers.whatsapp.WhatsAppParser;
import iped.properties.ExtraProperties;
import iped.properties.MediaTypes;
import iped.rcp.core.i18n.Messages;
import iped.rcp.tests.parity.UiLocale;
import iped.rcp.viewers.reference.ReferenceResolver.Kind;
import iped.rcp.viewers.reference.ReferenceResolver.Resolution;
import iped.utils.FileContentSource;
import iped.utils.PreviewStreamSource;
import iped.viewers.MultiViewer;
import iped.viewers.ReferencedFileViewer;
import iped.viewers.api.AttachmentSearcher;

/**
 * Task T095, step 4/4 (inventory VW-08): the rules of the referenced file
 * viewer of the Preview, against the legacy {@code ReferencedFileViewer}
 * itself, run on an instance made without its constructor (which builds Swing
 * panels) with a recording {@code MultiViewer}, a label and a searcher of the
 * test.
 * <ul>
 * <li>the types: the legacy {@code isSupportedType} answers the same for the
 * types of the viewer (the legacy constants of the parsers) and the types
 * around them;</li>
 * <li>what is shown ({@link ReferenceResolver}, the port of {@code loadFile},
 * {@code appendUfedFileId}, {@code load} and {@code detect*}): for an item
 * with {@code LINKED_ITEMS}, with a {@code UFED_FILE_ID}, with both and with
 * neither, a reference not found, a referenced item with a view file, with a
 * preview and plain, a type no viewer renders and content that is not an item,
 * the query searched, the content given to the multi-viewer (the same item,
 * or a source of the same file) and its type, the label (its text, or hidden)
 * and the action of a reference that cannot be shown are those of the legacy
 * viewer;</li>
 * <li>the texts of the label are the legacy texts of the viewer catalog.</li>
 * </ul>
 * The label, the Metadata part and the redirection through the multi-viewer
 * are checked in the Preview by the SWTBot {@code OfficeViewerTest} (legs
 * {@code q_} and {@code r_}).
 */
class ReferenceResolverParityTest {

    @TempDir
    Path tmp;

    @Test
    void theTypesAreThoseOfTheLegacyViewer() throws Exception {
        ReferencedFileViewer legacy = allocate(ReferencedFileViewer.class);
        ReferencedContentViewer viewer = new ReferencedContentViewer(null);
        List<String> types = new ArrayList<>(ReferencedContentViewer.TYPES);
        types.addAll(List.of("message/x-whatsapp-message", "application/x-whatsapp-chat", "message/rfc822", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                "application/x-emule-known-met", "application/x-emule-part-met", "application/x-shareaza-library-dat", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                "application/x-ufed-chat-preview", "image/jpeg", "application/octet-stream", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                "MESSAGE/X-WHATSAPP-ATTACHMENT", "message/x-whatsapp-attachment; charset=UTF-8", "")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        for (String type : types) {
            assertEquals(legacy.isSupportedType(type), viewer.supports(type), type);
        }
        assertFalse(viewer.supports(null));
        assertEquals(Set.of(WhatsAppParser.WHATSAPP_ATTACHMENT.toString(), TelegramParser.TELEGRAM_ATTACHMENT.toString(),
                SkypeParser.ATTACHMENT_MIME_TYPE, DiscordParser.ATTACH_MIME_TYPE,
                KnownMetParser.EMULE_KNOWN_MET_ENTRY_MIME_TYPE, PartMetParser.EMULE_PART_MET_ENTRY_MIME_TYPE,
                AresParser.ARES_ENTRY_MIME_TYPE, ShareazaLibraryDatParser.LIBRARY_DAT_ENTRY_MIME_TYPE,
                MediaTypes.UFED_ATTACHMENT_MIME.toString(), Win10MailParser.WIN10_MAIL_ATTACH.toString(),
                ThreemaParser.THREEMA_ATTACHMENT.toString()), ReferencedContentViewer.TYPES,
                "the types of the legacy constants");
    }

    @Test
    void whatIsShownFollowsTheLegacyViewer() throws Throwable {
        Path view = tmp.resolve("view file.html"); //$NON-NLS-1$
        Files.writeString(view, "<html><body><p>a view file</p></body></html>", StandardCharsets.UTF_8); //$NON-NLS-1$
        Map<String, Case> cases = new LinkedHashMap<>();
        Item plain = referenced("image/png"); //$NON-NLS-1$
        Item withView = referenced("application/vnd.ms-outlook"); //$NON-NLS-1$
        withView.setViewFile(view.toFile());
        Item withPreview = referenced("application/x-whatsapp-db"); //$NON-NLS-1$
        withPreview.setHasPreview(true);
        withPreview.setPreviewExt("html"); //$NON-NLS-1$
        Item unknown = referenced("application/x-iped-t095-unknown"); //$NON-NLS-1$
        Set<String> viewers = Set.of("image/png", "text/html"); //$NON-NLS-1$ //$NON-NLS-2$
        String ufed = QueryBuilder.escape(ExtraProperties.UFED_ID) + ":\"ufed-42\""; //$NON-NLS-1$

        cases.put("linked items", new Case(attachment("hash:AA", null), Map.of("hash:AA", plain), viewers)); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        cases.put("ufed file id", new Case(attachment(null, "ufed-42"), Map.of(ufed, plain), viewers)); //$NON-NLS-1$ //$NON-NLS-2$
        cases.put("both", new Case(attachment("hash:AA", "ufed-42"), Map.of("(hash:AA) " + ufed, plain), viewers)); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        cases.put("no query", new Case(attachment(null, null), Map.of(), viewers)); //$NON-NLS-1$
        cases.put("not found", new Case(attachment("hash:BB", null), Map.of(), viewers)); //$NON-NLS-1$ //$NON-NLS-2$
        cases.put("view file", new Case(attachment("hash:CC", null), Map.of("hash:CC", withView), viewers)); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        cases.put("preview", new Case(attachment("hash:DD", null), Map.of("hash:DD", withPreview), viewers)); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        cases.put("not supported", new Case(attachment("hash:EE", null), Map.of("hash:EE", unknown), viewers)); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        cases.put("not an item", new Case(new FileContentSource(view.toFile()), Map.of(), viewers)); //$NON-NLS-1$

        Tika tika = new Tika();
        Map<Kind, Integer> kinds = new HashMap<>();
        for (Map.Entry<String, Case> entry : cases.entrySet()) {
            String name = entry.getKey();
            Case c = entry.getValue();
            Legacy legacy = legacy(c);
            MapSearcher searcher = new MapSearcher(c.byQuery());
            Resolution port = ReferenceResolver.resolve(c.content(), searcher, c.viewers()::contains,
                    ReferenceResolver.Detector.of(tika));
            kinds.merge(port.kind(), 1, Integer::sum);
            assertEquals(legacy.queries(), searcher.queries, name + ": the queries searched");
            switch (port.kind()) {
                case SHOW:
                    assertNull(legacy.label(), name + ": no label");
                    assertEquals(0, legacy.actions(), name + ": no action");
                    assertEquals(legacy.type(), port.mediaType(), name + ": the type of the referenced content");
                    assertSame(legacy.content().getClass(), port.content().getClass(), name + ": the kind of content");
                    if (legacy.content() instanceof IItem) {
                        assertSame(legacy.content(), port.content(), name + ": the referenced item itself");
                    } else if (legacy.content() instanceof FileContentSource legacyFile) {
                        assertEquals(legacyFile.getTempFile(), ((FileContentSource) port.content()).getTempFile(), name);
                    }
                    break;
                case NOT_FOUND:
                    assertNull(legacy.content(), name);
                    assertEquals(legacyText("REFERENCE_NOT_FOUND") + port.query(), legacy.label(), name);
                    assertEquals(1, legacy.actions(), name + ": the Metadata part");
                    break;
                case NOT_SUPPORTED:
                    assertNull(legacy.content(), name);
                    assertEquals(legacyText("REFERENCE_NOT_SUPPORTED") + port.mediaType(), legacy.label(), name);
                    assertEquals(1, legacy.actions(), name + ": the Metadata part");
                    break;
                case NO_QUERY:
                    assertNull(legacy.content(), name);
                    assertNull(legacy.label(), name + ": no label");
                    assertEquals(1, legacy.actions(), name + ": the Metadata part");
                    break;
                default:
                    assertNull(legacy.content(), name);
                    assertNull(legacy.label(), name + ": no label");
                    assertEquals(0, legacy.actions(), name + ": no action");
                    break;
            }
        }
        assertEquals(Map.of(Kind.SHOW, 5, Kind.NOT_FOUND, 1, Kind.NOT_SUPPORTED, 1, Kind.NO_QUERY, 1, Kind.NOT_AN_ITEM, 1),
                kinds, "every outcome was compared");
        assertSame(PreviewStreamSource.class, ReferenceResolver.resolve(cases.get("preview").content(), //$NON-NLS-1$
                new MapSearcher(cases.get("preview").byQuery()), viewers::contains, ReferenceResolver.Detector.of(tika)) //$NON-NLS-1$
                .content().getClass());
    }

    /**
     * The label texts of the port are the legacy texts of the viewer catalog,
     * in the language of the legacy catalog ({@code iped.viewers.localization.Messages}
     * loads it once per JVM).
     */
    @Test
    void theLabelTextsAreTheLegacyTexts() throws Throwable {
        iped.viewers.localization.Messages.getString("ReferenceViewer.FileNotFound"); //$NON-NLS-1$
        Field field = iped.viewers.localization.Messages.class.getDeclaredField("RESOURCE_BUNDLE"); //$NON-NLS-1$
        field.setAccessible(true);
        ResourceBundle bundle = (ResourceBundle) field.get(null);
        Locale locale = bundle.getLocale();
        if (locale == null || locale.getLanguage().isEmpty()) {
            locale = Locale.ENGLISH; // the root catalog
        }
        UiLocale.run(locale, () -> {
            assertEquals(legacyText("REFERENCE_NOT_FOUND"), //$NON-NLS-1$
                    Messages.getString(ReferencedContentViewer.VIEWER_BUNDLE, ReferencedContentViewer.NOT_FOUND_KEY));
            assertEquals(legacyText("REFERENCE_NOT_SUPPORTED"), //$NON-NLS-1$
                    Messages.getString(ReferencedContentViewer.VIEWER_BUNDLE, ReferencedContentViewer.NOT_SUPPORTED_KEY));
        });
    }

    // ------------------------------------------------------------------

    /** An item to show, its searches and the types the viewers of the Preview render. */
    private record Case(IStreamSource content, Map<String, IItem> byQuery, Set<String> viewers) {
    }

    /** What the legacy viewer did: the queries, the content and type loaded, the label and the actions. */
    private record Legacy(List<String> queries, IStreamSource content, String type, String label, int actions) {
    }

    private static Legacy legacy(Case c) throws Exception {
        ReferencedFileViewer viewer = allocate(ReferencedFileViewer.class);
        RecordingMultiViewer multi = allocate(RecordingMultiViewer.class);
        multi.supported = c.viewers();
        JLabel label = new JLabel();
        AtomicInteger actions = new AtomicInteger();
        MapSearcher searcher = new MapSearcher(c.byQuery());
        set(viewer, "multiViewer", multi); //$NON-NLS-1$
        set(viewer, "attachSearcher", searcher); //$NON-NLS-1$
        set(viewer, "typeNotSupported", label); //$NON-NLS-1$
        set(viewer, "actionIfNotLoaded", (Runnable) actions::incrementAndGet); //$NON-NLS-1$
        viewer.loadFile(c.content(), Set.of());
        // the legacy action runs later on the EDT (SwingUtilities.invokeLater)
        SwingUtilities.invokeAndWait(() -> {
            // nothing: the queued action ran before
        });
        String[] text = new String[1];
        SwingUtilities.invokeAndWait(() -> text[0] = label.isVisible() ? label.getText() : null);
        return new Legacy(searcher.queries, multi.content, multi.type, text[0], actions.get());
    }

    /** The searches of the test, for the legacy viewer and the port. */
    private static final class MapSearcher implements AttachmentSearcher, ReferenceResolver.Searcher {
        final List<String> queries = new ArrayList<>();
        private final Map<String, IItem> byQuery;

        MapSearcher(Map<String, IItem> byQuery) {
            this.byQuery = byQuery;
        }

        @Override
        public IItem getItem(String luceneQuery) {
            queries.add(luceneQuery);
            return byQuery.get(luceneQuery);
        }

        @Override
        public String escapeQuery(String query) {
            return QueryBuilder.escape(query);
        }

        @Override
        public File getTmpFile(String luceneQuery) {
            return null;
        }

        @Override
        public List<IItem> getItems(String luceneQuery) {
            return List.of();
        }

        @Override
        public void checkItem(String luceneQuery, boolean checked) {
            // not used by the viewer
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
            // not used by the viewer
        }
    }

    /**
     * The multi-viewer of the legacy viewer: the types it renders and what it
     * was asked to load. Made without its constructor (Swing panels).
     */
    static class RecordingMultiViewer extends MultiViewer {
        Set<String> supported;
        IStreamSource content;
        String type;

        @Override
        public boolean isSupportedType(String contentType) {
            return supported.contains(contentType);
        }

        @Override
        public void loadFile(IStreamSource loaded, String contentType, Set<String> highlightTerms) {
            content = loaded;
            type = contentType;
        }
    }

    private static Item attachment(String linkedItems, String ufedFileId) {
        Item item = new Item();
        item.setName("attachment"); //$NON-NLS-1$
        item.setMediaType(WhatsAppParser.WHATSAPP_ATTACHMENT);
        if (linkedItems != null) {
            item.getMetadata().set(ExtraProperties.LINKED_ITEMS, linkedItems);
        }
        if (ufedFileId != null) {
            item.getMetadata().set(ExtraProperties.UFED_FILE_ID, ufedFileId);
        }
        return item;
    }

    private static Item referenced(String type) {
        Item item = new Item();
        item.setName("referenced"); //$NON-NLS-1$
        item.setMediaType(MediaType.parse(type));
        return item;
    }

    private static String legacyText(String field) throws ReflectiveOperationException {
        Field text = ReferencedFileViewer.class.getDeclaredField(field);
        text.setAccessible(true);
        return (String) text.get(null);
    }

    private static void set(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = ReferencedFileViewer.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    static <T> T allocate(Class<T> type) throws ReflectiveOperationException {
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe", true, ClassLoader.getPlatformClassLoader()); //$NON-NLS-1$
        Field field = unsafeClass.getDeclaredField("theUnsafe"); //$NON-NLS-1$
        field.setAccessible(true);
        Object unsafe = field.get(null);
        return type.cast(unsafeClass.getMethod("allocateInstance", Class.class).invoke(unsafe, type)); //$NON-NLS-1$
    }

    @Test
    void appendingTheUfedFileIdIsTheLegacyRule() throws Exception {
        ReferencedFileViewer legacy = allocate(ReferencedFileViewer.class);
        MapSearcher searcher = new MapSearcher(Map.of());
        set(legacy, "attachSearcher", searcher); //$NON-NLS-1$
        java.lang.reflect.Method append = ReferencedFileViewer.class.getDeclaredMethod("appendUfedFileId", IItem.class, //$NON-NLS-1$
                String.class);
        append.setAccessible(true);
        for (String linked : new String[] { null, "hash:AA", "name:\"a b\"" }) { //$NON-NLS-1$ //$NON-NLS-2$
            for (String ufed : new String[] { null, "123", "a\"b" }) { //$NON-NLS-1$ //$NON-NLS-2$
                Item item = attachment(linked, ufed);
                assertEquals(append.invoke(legacy, item, linked), ReferenceResolver.appendUfedFileId(item, linked, searcher),
                        linked + " / " + ufed);
            }
        }
        assertTrue(ReferenceResolver.appendUfedFileId(attachment(null, "1"), null, searcher) //$NON-NLS-1$
                .startsWith(QueryBuilder.escape(ExtraProperties.UFED_ID)));
    }
}
