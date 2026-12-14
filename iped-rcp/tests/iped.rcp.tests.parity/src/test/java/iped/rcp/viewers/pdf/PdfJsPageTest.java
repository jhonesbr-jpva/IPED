package iped.rcp.viewers.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import iped.rcp.viewers.image.FaceOverlay;
import iped.rcp.viewers.web.ContentServer;

/**
 * T136 (inventory VW-07; user decision DS-01 (a); research R15.3 and R15.8,
 * spike S2) - the page of pdf.js the PDF viewer serves, made from the
 * {@code web/viewer.html} of the vendored pdf.js 6.5.438 legacy dist (read from
 * the class path, as the viewer reads it): the policy meta of the dist is gone
 * (the delivery sends {@code CSP_PDFJS} as a header), the four relative
 * references point to the {@code pdfjs/} route, the script and the style
 * sheet of the application come before the modules of pdf.js and after its
 * style sheet, and the options travel in a JSON data block that no term can
 * close; plus the rules of the viewer without a browser: the locales of the
 * six catalogs, the terms, the schemes of the links and the name of a saved
 * copy.
 */
class PdfJsPageTest {

    private static final String BASE = "http://127.0.0.1:4321/0123456789abcdef0123456789abcdef/pdfjs/"; //$NON-NLS-1$
    private static final String FILE = "http://127.0.0.1:4321/0123456789abcdef0123456789abcdef/item/940000000000000001"; //$NON-NLS-1$
    private static final String SCRIPT = "http://127.0.0.1:4321/0123456789abcdef0123456789abcdef/res/ipedpdf.js"; //$NON-NLS-1$
    private static final String STYLE = "http://127.0.0.1:4321/0123456789abcdef0123456789abcdef/res/ipedpdf.css"; //$NON-NLS-1$

    private static final Pattern SCRIPT_SRC = Pattern.compile("<script[^>]*\\ssrc=\"([^\"]+)\"[^>]*>"); //$NON-NLS-1$
    private static final Pattern STYLESHEETS = Pattern.compile("<link rel=\"stylesheet\" href=\"([^\"]+)\""); //$NON-NLS-1$

    @Test
    void thePageOfTheDistIsMadeIntoTheDocumentOfAStamp() throws Exception {
        String viewer = PdfJsPage.viewerHtml();
        assertTrue(viewer.contains("http-equiv=\"Content-Security-Policy\""), "the dist page has its policy meta");
        PdfJsPage.Config config = new PdfJsPage.Config(BASE, FILE, 940_000_000_000_000_001L, "pt-BR", true, //$NON-NLS-1$
                List.of("alpha", "Beta"), false, PdfJsPage.MIN_CHROME); //$NON-NLS-1$ //$NON-NLS-2$
        String page = new String(PdfJsPage.assemble(viewer, config, SCRIPT, STYLE), StandardCharsets.UTF_8);

        assertFalse(page.contains("Content-Security-Policy"), "the policy goes as a header, not in a meta");
        for (String[] reference : PdfJsPage.REFERENCES) {
            assertFalse(page.contains(reference[0]), "relative reference left: " + reference[0]);
            assertTrue(page.contains("\"" + BASE + reference[1] + "\""), "absolute reference to " + reference[1]);
        }
        assertTrue(page.contains("<link rel=\"resource\" type=\"application/l10n\" href=\"" + BASE //$NON-NLS-1$
                + "web/locale/locale.json\""), "the l10n index of pdf.js keeps its link element");

        // scripts: the data block, then the classic script of the application, then the modules of pdf.js
        List<String> sources = new ArrayList<>();
        Matcher scripts = SCRIPT_SRC.matcher(page);
        while (scripts.find()) {
            sources.add(scripts.group(1));
        }
        assertEquals(List.of(SCRIPT, BASE + "build/pdf.mjs", BASE + "web/viewer.mjs"), sources, //$NON-NLS-1$ //$NON-NLS-2$
                "the script of the application runs before the modules of pdf.js");
        int block = page.indexOf("<script type=\"application/json\" id=\"" + PdfJsPage.CONFIG_ID + "\">"); //$NON-NLS-1$ //$NON-NLS-2$
        assertTrue(block > 0 && block < page.indexOf(SCRIPT), "the options come before the script that reads them");
        List<String> sheets = new ArrayList<>();
        Matcher links = STYLESHEETS.matcher(page);
        while (links.find()) {
            sheets.add(links.group(1));
        }
        assertEquals(List.of(BASE + "web/viewer.css", STYLE), sheets, "the rules of the application follow viewer.css"); //$NON-NLS-1$
        assertTrue(page.indexOf("<meta charset=\"utf-8\" />") < 1024, "the charset stays in the first 1024 bytes"); //$NON-NLS-1$

        JsonObject options = JsonParser.parseString(configBlock(page)).getAsJsonObject();
        assertEquals(BASE, options.get("base").getAsString()); //$NON-NLS-1$
        assertEquals(FILE, options.get("file").getAsString()); //$NON-NLS-1$
        assertEquals("940000000000000001", options.get("stamp").getAsString(), "the stamp as a string, every digit kept"); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("pt-BR", options.get("locale").getAsString()); //$NON-NLS-1$ //$NON-NLS-2$
        assertTrue(options.get("dark").getAsBoolean()); //$NON-NLS-1$
        assertFalse(options.get("toolbar").getAsBoolean()); //$NON-NLS-1$
        assertEquals(PdfJsPage.MIN_CHROME, options.get("minChrome").getAsInt()); //$NON-NLS-1$
        JsonArray terms = options.getAsJsonArray("terms"); //$NON-NLS-1$
        assertEquals(2, terms.size());
        assertEquals("alpha", terms.get(0).getAsString()); //$NON-NLS-1$
    }

    @Test
    void noTermCanCloseTheDataBlock() throws Exception {
        String hostile = "</script><script>window.__owned=1</script><!--\u2028\u00e9"; //$NON-NLS-1$
        PdfJsPage.Config config = new PdfJsPage.Config(BASE, FILE, 1, "en-US", false, List.of(hostile), true, //$NON-NLS-1$
                PdfJsPage.MIN_CHROME);
        String page = new String(PdfJsPage.assemble(PdfJsPage.viewerHtml(), config, SCRIPT, STYLE),
                StandardCharsets.UTF_8);
        String block = configBlock(page);
        assertFalse(block.contains("<") || block.contains(">") || block.contains("\u2028"), block);
        assertTrue(block.chars().allMatch(c -> c < 0x80), "the block is ASCII: " + block);
        assertFalse(page.contains("window.__owned=1</script>"), "the term never becomes markup");
        assertEquals(hostile, JsonParser.parseString(block).getAsJsonObject().getAsJsonArray("terms").get(0) //$NON-NLS-1$
                .getAsString(), "the page reads the term back as it was");
    }

    @Test
    void aDistWithoutTheExpectedPageIsRefused() {
        PdfJsPage.Config config = new PdfJsPage.Config(BASE, FILE, 1, "en-US", false, List.of(), true, 125); //$NON-NLS-1$
        assertThrows(IllegalStateException.class,
                () -> PdfJsPage.assemble("<html><head><title>x</title></head></html>", config, SCRIPT, STYLE));
    }

    @Test
    void theSixCatalogsMapToTheShippedLocalesOfPdfJs() {
        assertEquals("pt-BR", PdfJsPage.localeOf(Locale.forLanguageTag("pt-BR"))); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("pt-BR", PdfJsPage.localeOf(Locale.forLanguageTag("pt"))); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("es-AR", PdfJsPage.localeOf(Locale.forLanguageTag("es-AR"))); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("de", PdfJsPage.localeOf(Locale.GERMANY)); //$NON-NLS-1$
        assertEquals("fr", PdfJsPage.localeOf(Locale.FRANCE)); //$NON-NLS-1$
        assertEquals("it", PdfJsPage.localeOf(Locale.ITALY)); //$NON-NLS-1$
        assertEquals("en-US", PdfJsPage.localeOf(Locale.ENGLISH)); //$NON-NLS-1$
        assertEquals("en-US", PdfJsPage.localeOf(Locale.JAPAN), "a locale without a catalog: English"); //$NON-NLS-1$
        assertEquals("en-US", PdfJsPage.localeOf(null)); //$NON-NLS-1$
        assertEquals(Set.of("en-US", "pt-BR", "es-AR", "de", "fr", "it"), Set.copyOf(PdfJsPage.LOCALES)); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
    }

    @Test
    void theTermsAreTheTextTermsOfTheInput() {
        List<String> terms = PdfJsPage.terms(Set.of("zeta", " ", "", "alpha", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                FaceOverlay.HIGHLIGHT_LOCATION + "10,10,20,20")); //$NON-NLS-1$
        assertEquals(List.of("alpha", "zeta"), terms); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals(List.of(), PdfJsPage.terms(null));
    }

    @Test
    void onlyHttpHttpsAndMailtoLinksGoToTheBrowserOfTheSystem() {
        assertEquals(Set.of("http", "https", "mailto"), PdfJsContentViewer.LINK_SCHEMES); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        assertEquals("https", PdfJsContentViewer.schemeOf("HTTPS://example.org/a?b=c#d")); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("mailto", PdfJsContentViewer.schemeOf("mailto:someone@example.org")); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("javascript", PdfJsContentViewer.schemeOf("javascript:alert(1)")); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("file", PdfJsContentViewer.schemeOf("file:///C:/Windows/notepad.exe")); //$NON-NLS-1$ //$NON-NLS-2$
        assertFalse(PdfJsContentViewer.LINK_SCHEMES.contains(PdfJsContentViewer.schemeOf("ftp://example.org/"))); //$NON-NLS-1$
        assertNull(PdfJsContentViewer.schemeOf("not a url")); //$NON-NLS-1$
        assertNull(PdfJsContentViewer.schemeOf(null));
    }

    @Test
    void theSavedCopyIsNamedAfterTheItem() {
        assertEquals("report.pdf", PdfJsContentViewer.suggestedName("report.pdf")); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("REPORT.PDF", PdfJsContentViewer.suggestedName("REPORT.PDF")); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("carved-123.pdf", PdfJsContentViewer.suggestedName("carved-123")); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("document.pdf", PdfJsContentViewer.suggestedName(null)); //$NON-NLS-1$
    }

    @Test
    void thePolicyOfThePageRunsNoEvalAndReachesNoNetwork() {
        String policy = ContentServer.CSP_PDFJS;
        assertTrue(policy.contains("script-src 'self' 'wasm-unsafe-eval';"), policy); //$NON-NLS-1$
        assertFalse(policy.contains("'unsafe-eval'"), "no eval: " + policy); //$NON-NLS-1$
        assertTrue(policy.contains("connect-src 'self' swt:;"), policy); //$NON-NLS-1$
        assertTrue(policy.contains("worker-src 'self';"), policy); //$NON-NLS-1$
        assertTrue(policy.contains("base-uri 'none'"), policy); //$NON-NLS-1$
        assertFalse(policy.contains("*"), "no wildcard source: " + policy); //$NON-NLS-1$
    }

    private static String configBlock(String page) {
        String open = "<script type=\"application/json\" id=\"" + PdfJsPage.CONFIG_ID + "\">"; //$NON-NLS-1$ //$NON-NLS-2$
        int start = page.indexOf(open);
        assertTrue(start >= 0, "the data block of the options");
        int end = page.indexOf("</script>", start); //$NON-NLS-1$
        return page.substring(start + open.length(), end);
    }
}
