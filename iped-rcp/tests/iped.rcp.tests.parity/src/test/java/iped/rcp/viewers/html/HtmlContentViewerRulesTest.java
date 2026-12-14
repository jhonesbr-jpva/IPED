package iped.rcp.viewers.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.rcp.core.i18n.Messages;
import iped.utils.FileContentSource;
import iped.viewers.HtmlViewer;

/**
 * T133 (inventory VW-05 and VW-28) — the rules of the SWT HTML viewer that need
 * no web engine, against the legacy {@code HtmlViewer}:
 * <ul>
 * <li>the media types: the legacy {@code isSupportedType} answers the same for
 * the four types of the viewer and for the types around them (the legacy
 * method runs on an instance made without its constructor, which builds a
 * {@code JFXPanel}: no AWT or JavaFX toolkit starts);</li>
 * <li>the terms in the order the legacy viewer walked them (the iteration order
 * of the {@code HashSet} of the legacy {@code FileProcessor}), which decides
 * the hit when two terms start at the same position;</li>
 * <li>the page of a document of more than 10 MB (the legacy limit,
 * {@code HtmlViewer.MAX_SIZE}): the legacy text and link (legacy keys of the
 * viewer catalog, escaped), the link of the page script of the nonce, nothing
 * of the document;</li>
 * <li>the text of the degraded viewer, without the text of scripts and style
 * sheets.</li>
 * </ul>
 * The highlight itself is compared with the legacy one on the pages the web
 * engine builds, in the SWTBot {@code HtmlViewerTest}.
 */
class HtmlContentViewerRulesTest {

    private static final String NONCE = "AbCdEfGhIjKlMnOpQrStUv";

    @Test
    void theViewerTakesTheTypesOfTheLegacyViewer() throws Exception {
        HtmlViewer legacy = legacyWithoutConstructor();
        HtmlContentViewer viewer = new HtmlContentViewer();
        List<String> types = List.of("text/html", "application/xhtml+xml", "text/asp", "text/aspdotnet",
                "text/plain", "application/xml", "text/xml", "message/rfc822", "application/pdf", "image/png",
                "text/html; charset=UTF-8", "TEXT/HTML", "application/x-asp", "text/x-asp", "text/css");
        for (String type : types) {
            assertEquals(legacy.isSupportedType(type), viewer.supports(type), type);
        }
        assertEquals(Set.of("text/html", "application/xhtml+xml", "text/asp", "text/aspdotnet"),
                HtmlContentViewer.TYPES);
        assertEquals(10_000_000L, HtmlContentViewer.MAX_SIZE, "the legacy limit");
        assertEquals(legacyMaxSize(), HtmlContentViewer.MAX_SIZE, "the legacy HtmlViewer.MAX_SIZE");
    }

    @Test
    void theTermsGoInTheOrderOfTheLegacyHashSet() {
        Set<String> terms = new LinkedHashSet<>(List.of("zeta", "alpha", "iped", "ip", "evidência", "a", "b c"));
        Set<String> legacy = new HashSet<>();
        legacy.addAll(terms);
        assertEquals(new ArrayList<>(legacy), HtmlContentViewer.legacyTermOrder(terms));
        assertEquals(List.of(), HtmlContentViewer.legacyTermOrder(Set.of()));
        assertEquals(List.of(), HtmlContentViewer.legacyTermOrder(null));
    }

    @Test
    void theTooBigPageHasTheLegacyTextAndTheLinkAndNothingOfTheDocument() {
        String page = HtmlContentViewer.tooBigPage(NONCE);
        String tooBig = Messages.getString(HtmlContentViewer.VIEWER_BUNDLE, HtmlContentViewer.TOO_BIG_KEY);
        String open = Messages.getString(HtmlContentViewer.VIEWER_BUNDLE, HtmlContentViewer.OPEN_KEY);
        assertFalse(tooBig.startsWith("!"), "legacy key " + HtmlContentViewer.TOO_BIG_KEY + " in the viewer catalog");
        assertFalse(open.startsWith("!"), "legacy key " + HtmlContentViewer.OPEN_KEY + " in the viewer catalog");
        assertTrue(page.contains(escape(tooBig) + "<br><br><a id=\"" + HtmlContentViewer.OPEN_LINK_ID + "\" href=\"#\">"
                + escape(open) + "</a>"), page);
        assertTrue(page.contains("<meta charset=\"utf-8\">"), "the localized text goes in UTF-8");
        assertTrue(page.contains("<body class=\"ipedtheme\">"), "the page of the application follows the theme");
        assertTrue(page.contains("<script nonce=\"" + NONCE + "\">"), "the link is wired by the script of the nonce");
        assertTrue(page.contains("window.app.openExternal()"), "the link calls the bridge of the legacy FileHandler");
        assertFalse(page.contains("onclick"), "no inline handler: the policy of the viewer keeps them off");
        assertEquals("&lt;b&gt; &amp; c", escape("<b> & c"));
    }

    @Test
    void theDegradedViewerShowsTheTextWithoutScriptsAndStyles(@TempDir Path dir) throws IOException {
        Path html = dir.resolve("page.html");
        Files.writeString(html, "<html><head><title>T</title><style>p { color: red }</style>"
                + "<script>var hidden = 'script text';</script></head><body><p>Visible évidence</p>"
                + "<script>var other = 'more script';</script><p>Second</p></body></html>", StandardCharsets.UTF_8);
        String text = HtmlContentViewer.textOf(new FileContentSource(html.toFile()));
        assertTrue(text.contains("Visible évidence") && text.contains("Second"), text);
        assertFalse(text.contains("script text") || text.contains("more script") || text.contains("color: red"), text);
        assertEquals("", HtmlContentViewer.textOf(new FileContentSource(new File(dir.toFile(), "missing.html"))),
                "an unreadable document gives an empty text");
    }

    /** The escaping of the page of the viewer, through its own method. */
    private static String escape(String text) {
        try {
            Method escape = HtmlContentViewer.class.getDeclaredMethod("escape", String.class);
            escape.setAccessible(true);
            return (String) escape.invoke(null, text);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /**
     * The legacy viewer without its constructor (it builds a {@code JFXPanel}
     * and starts JavaFX): {@code isSupportedType} reads no field.
     */
    static HtmlViewer legacyWithoutConstructor() throws ReflectiveOperationException {
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe", true, ClassLoader.getPlatformClassLoader());
        Field field = unsafeClass.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        Object unsafe = field.get(null);
        return (HtmlViewer) unsafeClass.getMethod("allocateInstance", Class.class).invoke(unsafe, HtmlViewer.class);
    }

    private static long legacyMaxSize() throws ReflectiveOperationException {
        Field field = HtmlViewer.class.getDeclaredField("MAX_SIZE");
        field.setAccessible(true);
        return ((Number) field.get(null)).longValue();
    }
}
