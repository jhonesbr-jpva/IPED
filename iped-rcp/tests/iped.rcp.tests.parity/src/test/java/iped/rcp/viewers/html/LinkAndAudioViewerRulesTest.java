package iped.rcp.viewers.html;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;

import javax.imageio.ImageIO;
import javax.swing.UIManager;

import org.eclipse.swt.graphics.RGB;
import org.junit.jupiter.api.Test;

import iped.engine.Version;
import iped.engine.data.Item;
import iped.parsers.discord.DiscordParser;
import iped.parsers.mail.win10.Win10MailParser;
import iped.parsers.shareaza.ShareazaDownloadParser;
import iped.parsers.skype.SkypeParser;
import iped.parsers.telegram.TelegramParser;
import iped.parsers.threema.ThreemaParser;
import iped.parsers.whatsapp.WhatsAppParser;
import iped.properties.ExtraProperties;
import iped.rcp.core.items.ViewerScroll;
import iped.rcp.viewers.web.ViewerTheme;
import iped.viewers.AudioViewer;
import iped.viewers.HtmlLinkViewer;

/**
 * T134 (inventory VW-04, VW-05, VW-31 and TA-05/TA-06) — the rules of the SWT
 * viewers of the chats, of the previews with links and of the audio card that
 * need no web engine, against the legacy {@code HtmlLinkViewer} and
 * {@code AudioViewer}:
 * <ul>
 * <li>the media types: the legacy {@code isSupportedType} answers the same for
 * the types of each viewer and for the types around them (the legacy methods
 * run on instances made without their constructors, which build a
 * {@code JFXPanel}: no AWT or JavaFX toolkit starts);</li>
 * <li>the page of the audio card is the page of the legacy
 * {@code generatePreview} (the legacy code, run on such an instance), on the
 * light theme (no {@code Viewer.background}) and on the dark theme (the colors
 * of the legacy {@code DarkTheme} in the Swing defaults), with a transcription,
 * without one, with its confidence, its duration and its type or without them,
 * and with characters HTML escapes; the play icon is the legacy art, whose
 * pixels the legacy encoded again;</li>
 * <li>the scroll targets of the viewers ({@link ViewerScroll}): an id, a name,
 * and a request that only serves the selection it was made for.</li>
 * </ul>
 * The pages themselves, the bridge and the scroll are checked in the web
 * engine by the SWTBot {@code ChatViewerTest}.
 */
class LinkAndAudioViewerRulesTest {

    /** The legacy colors of the dark theme ({@code DarkTheme.java:31-32}). */
    private static final Color DARK_BACKGROUND = new Color(29, 38, 47);
    private static final Color DARK_FOREGROUND = Color.white;

    @Test
    void theChatViewerTakesTheTypesOfTheLegacyHtmlLinkViewer() throws Exception {
        HtmlLinkViewer legacy = allocate(HtmlLinkViewer.class);
        LinkContentViewer viewer = new LinkContentViewer();
        List<String> types = new ArrayList<>(LinkContentViewer.TYPES);
        types.addAll(List.of("text/html", "application/xhtml+xml", "message/rfc822", "message/x-emlx",
                "application/vnd.ms-outlook", "application/x-ufed-chat-preview", "application/x-ufed-chat-preview-whatsapp",
                "application/x-whatsapp-db", "application/x-telegram-db", "application/x-emule-known-met",
                "application/x-shareaza-library-dat", "audio/mpeg", "text/plain", "APPLICATION/X-WHATSAPP-CHAT",
                "application/x-whatsapp-chat; charset=UTF-8"));
        for (String type : types) {
            assertEquals(legacy.isSupportedType(type), viewer.supports(type), type);
        }
        assertEquals(Set.of(WhatsAppParser.WHATSAPP_CHAT.toString(), ThreemaParser.THREEMA_CHAT.toString(),
                SkypeParser.CONVERSATION_MIME_TYPE, SkypeParser.FILETRANSFER_MIME_TYPE,
                HtmlLinkViewer.UFED_HTML_REPORT_MIME, HtmlLinkViewer.PREVIEW_WITH_LINKS_MIME,
                TelegramParser.TELEGRAM_CHAT.toString(), Win10MailParser.WIN10_MAIL_MSG.toString(),
                DiscordParser.CHAT_MIME_TYPE_HTML, ShareazaDownloadParser.SHAREAZA_DOWNLOAD_META),
                LinkContentViewer.TYPES, "the types of the legacy constants");
    }

    @Test
    void theAudioViewerTakesEveryAudioTypeAsTheLegacyOne() throws Exception {
        AudioViewer legacy = allocate(AudioViewer.class);
        AudioContentViewer viewer = new AudioContentViewer();
        for (String type : List.of("audio/mpeg", "audio/ogg", "audio/x-wav", "audio/vnd.wave", "audio/opus",
                "audio/", "audio", "video/mp4", "application/ogg", "AUDIO/MPEG", "text/plain")) {
            assertEquals(legacy.isSupportedType(type), viewer.supports(type), type);
        }
        assertFalse(viewer.supportsSearchInViewer(), "no in-viewer search, as the legacy audio viewer");
    }

    @Test
    void theAudioCardIsTheLegacyCardOnTheLightTheme() throws Exception {
        compareCards(null, null, ViewerTheme.light());
    }

    @Test
    void theAudioCardIsTheLegacyCardOnTheDarkTheme() throws Exception {
        compareCards(DARK_BACKGROUND, DARK_FOREGROUND,
                ViewerTheme.of(new RGB(29, 38, 47), new RGB(255, 255, 255)));
    }

    @Test
    void thePlayIconIsTheLegacyArt() throws Exception {
        String rcp = AudioCard.playIconBase64();
        assertFalse(rcp.isEmpty(), "the legacy play icon is in the wrapper: " + AudioCard.PLAY_ICON);
        // the legacy decoded the icon and encoded it again (AudioViewer.init)
        BufferedImage legacyImage;
        try (InputStream in = Version.class.getResourceAsStream(AudioCard.PLAY_ICON)) {
            assertNotNull(in, AudioCard.PLAY_ICON);
            BufferedImage read = ImageIO.read(in);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(read, "png", out);
            legacyImage = ImageIO.read(new ByteArrayInputStream(out.toByteArray()));
        }
        BufferedImage rcpImage = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(rcp)));
        assertEquals(legacyImage.getWidth(), rcpImage.getWidth());
        assertEquals(legacyImage.getHeight(), rcpImage.getHeight());
        assertArrayEquals(legacyImage.getRGB(0, 0, legacyImage.getWidth(), legacyImage.getHeight(), null, 0,
                legacyImage.getWidth()),
                rcpImage.getRGB(0, 0, rcpImage.getWidth(), rcpImage.getHeight(), null, 0, rcpImage.getWidth()),
                "the pixels of the play icon of the legacy card");
    }

    @Test
    void aScrollTargetServesOnlyTheSelectionItWasMadeFor() {
        assertEquals("id:42", ViewerScroll.byId("42"));
        assertEquals("name:ABCDEF", ViewerScroll.byName("ABCDEF"));
        assertNull(ViewerScroll.byId(null));
        assertNull(ViewerScroll.byId(""));
        assertNull(ViewerScroll.byName(null));
        assertEquals("42", ViewerScroll.idOf(ViewerScroll.byId("42")));
        assertNull(ViewerScroll.nameOf(ViewerScroll.byId("42")));
        assertEquals("ABC:DEF", ViewerScroll.nameOf(ViewerScroll.byName("ABC:DEF")));
        assertNull(ViewerScroll.idOf(ViewerScroll.byName("x")));
        assertNull(ViewerScroll.idOf(null));
        iped.rcp.api.ItemId item = new iped.rcp.api.ItemId(0, 7);
        iped.rcp.api.SelectionContext selection = new iped.rcp.api.SelectionContext(item, List.of(item), "origin");
        iped.rcp.api.SelectionContext same = new iped.rcp.api.SelectionContext(item, List.of(item), "origin");
        ViewerScroll request = ViewerScroll.of(selection, ViewerScroll.byId("m7"));
        assertEquals("id:m7", ViewerScroll.targetOf(request, selection));
        assertNull(ViewerScroll.targetOf(request, same), "an equal selection made later is another selection");
        assertNull(ViewerScroll.targetOf(request, null));
        assertNull(ViewerScroll.targetOf("id:m7", selection), "only a request of the key counts");
        assertNull(ViewerScroll.of(selection, null), "no target, no request");
    }

    // ------------------------------------------------------------------

    /**
     * The card of each item of {@link #items()} equals the card of the legacy
     * {@code generatePreview} with the Swing colors {@code background} and
     * {@code foreground} ({@code null}: not set, as the legacy light theme)
     * and the same play icon.
     */
    private static void compareCards(Color background, Color foreground, ViewerTheme theme) throws Exception {
        Object savedBackground = UIManager.get("Viewer.background");
        Object savedForeground = UIManager.get("Viewer.foreground");
        UIManager.put("Viewer.background", background);
        UIManager.put("Viewer.foreground", foreground);
        try {
            AudioViewer legacy = allocate(AudioViewer.class);
            String icon = AudioCard.playIconBase64();
            set(AudioViewer.class, legacy, "playImgBase64", icon);
            Method generate = AudioViewer.class.getDeclaredMethod("generatePreview", iped.data.IItemReader.class);
            generate.setAccessible(true);
            int compared = 0;
            for (Item item : items()) {
                String expected;
                try {
                    expected = (String) generate.invoke(legacy, item);
                } catch (InvocationTargetException e) {
                    throw new AssertionError("the legacy card failed", e.getCause());
                }
                String actual = AudioCard.html(item, theme, icon);
                assertEquals(expected, actual, "the card of " + describe(item));
                compared++;
            }
            assertEquals(items().size(), compared);
        } finally {
            UIManager.put("Viewer.background", savedBackground);
            UIManager.put("Viewer.foreground", savedForeground);
        }
    }

    /** Audio items with and without each value the card shows. */
    private static List<Item> items() {
        List<Item> items = new ArrayList<>();
        items.add(item("Olá, a evidência do iped está aqui.", "0.8765", "3725.4", "mp3", "0123456789ABCDEF0123456789ABCDEF"));
        items.add(item(null, null, "59.9", "ogg", "FEDCBA9876543210FEDCBA9876543210"));
        items.add(item("short", "0.05", "0.4", null, null));
        items.add(item("<b>tags</b> & \"quotes\" 'single' iped", "not a number", "125", "wav", "AA"));
        items.add(item("only text", "", "", "opus", "BB"));
        items.add(item(null, "0.9", "-3", null, "CC"));
        items.add(item("dois minutos", "1", "120", "m4a", "DD"));
        return items;
    }

    private static Item item(String transcription, String confidence, String duration, String type, String hash) {
        Item item = new Item();
        if (transcription != null) {
            item.getMetadata().set(ExtraProperties.TRANSCRIPT_ATTR, transcription);
        }
        if (confidence != null) {
            item.getMetadata().set(ExtraProperties.CONFIDENCE_ATTR, confidence);
        }
        if (duration != null) {
            item.getMetadata().set(ExtraProperties.AUDIO_META_PREFIX + "xmpDM:duration", duration);
        }
        item.setType(type);
        item.setHash(hash);
        return item;
    }

    private static String describe(Item item) {
        return "transcription=" + item.getMetadata().get(ExtraProperties.TRANSCRIPT_ATTR) + " type=" + item.getType()
                + " hash=" + item.getHash();
    }

    /** An instance of a legacy viewer made without its constructor (which builds a {@code JFXPanel}). */
    static <T> T allocate(Class<T> type) throws ReflectiveOperationException {
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe", true, ClassLoader.getPlatformClassLoader());
        Field field = unsafeClass.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        Object unsafe = field.get(null);
        return type.cast(unsafeClass.getMethod("allocateInstance", Class.class).invoke(unsafe, type));
    }

    private static void set(Class<?> owner, Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void theCardOfAnItemWithoutTranscriptionHasTheLegacyText() {
        Item item = item(null, null, null, "mp3", "EE");
        String card = AudioCard.html(item, ViewerTheme.light(), "");
        String text = iped.rcp.core.i18n.Messages.getString(AudioCard.VIEWER_BUNDLE, "AudioViewer.NoTranscription");
        assertFalse(text.startsWith("!"), "legacy key AudioViewer.NoTranscription in the viewer catalog");
        assertTrue(card.contains("<font color=\"gray\"> [" + text + "] </font>"), card);
        assertTrue(card.contains("onclick=\"app.open('hash:EE')\""), "the play button opens the item by its hash");
    }
}
