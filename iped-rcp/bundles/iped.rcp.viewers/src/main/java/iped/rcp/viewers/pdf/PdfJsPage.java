package iped.rcp.viewers.pdf;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import iped.rcp.viewers.image.FaceOverlay;
import iped.rcp.viewers.web.BrowserShims;

/**
 * The page of pdf.js that the PDF viewer of the preview serves for one item
 * (task T136; user decision DS-01 (a) of 2026-12-08; research R15.8 and
 * R15.11, spike S2): {@code web/viewer.html} of the pdf.js 6.5.438 legacy dist
 * (folder {@code web/vendor/pdfjs/} of this bundle, served unchanged by the
 * {@code pdfjs/} route of the local delivery), made into a document of the
 * stamp of the item:
 * <ul>
 * <li>the {@code Content-Security-Policy} meta of the dist is removed: the
 * delivery sends the policy of the page as a header
 * ({@code ContentServer.CSP_PDFJS}); two policies would intersect, and the
 * {@code connect-src *} of the meta does not match the {@code swt:} scheme the
 * {@code BrowserFunction}s of WebKitGTK use;</li>
 * <li>its four relative references ({@link #REFERENCES}: the l10n index, the
 * library, the style sheet and the viewer module) become absolute URLs of the
 * {@code pdfjs/} route, so the document keeps its own URL (the fragments of
 * the destinations of pdf.js stay fragments of the document the navigation
 * veto allows) without a {@code base} element;</li>
 * <li>the options of the page go in a JSON data block ({@value #CONFIG_ID},
 * never run as a script) read by {@code ipedpdf.js}, a classic script of the
 * application placed before the modules of pdf.js, and {@code ipedpdf.css}
 * follows {@code viewer.css}.</li>
 * </ul>
 * No toolkit; any thread.
 */
public final class PdfJsPage {

    /** Class path of the viewer page of the pdf.js dist. */
    public static final String VIEWER_HTML = "/web/vendor/pdfjs/web/viewer.html"; //$NON-NLS-1$

    /** Element id of the JSON data block with the options of the page. */
    public static final String CONFIG_ID = "ipedPdfConfig"; //$NON-NLS-1$

    /** Script of the application in the page (route {@code res/}). */
    public static final String SCRIPT = "ipedpdf.js"; //$NON-NLS-1$

    /** Style sheet of the application in the page (route {@code res/}). */
    public static final String STYLE = "ipedpdf.css"; //$NON-NLS-1$

    /**
     * Oldest Chromium engine (the WebView2 runtime on Windows) the legacy
     * build of pdf.js 6.5.438 supports: its Babel and browserslist targets,
     * {@code ENV_TARGETS} of the {@code gulpfile.mjs} of the release tag
     * ({@code "Chrome >= 125", "Safari >= 18"}; spike S2). The page reports an
     * older engine as a failure, and the viewer falls back to the first page.
     */
    public static final int MIN_CHROME = 125;

    /** The relative references of {@code viewer.html} and the path below the dist each one points to. */
    static final List<String[]> REFERENCES = List.of(
            new String[] { "href=\"locale/locale.json\"", "web/locale/locale.json" }, //$NON-NLS-1$ //$NON-NLS-2$
            new String[] { "src=\"../build/pdf.mjs\"", "build/pdf.mjs" }, //$NON-NLS-1$ //$NON-NLS-2$
            new String[] { "href=\"viewer.css\"", "web/viewer.css" }, //$NON-NLS-1$ //$NON-NLS-2$
            new String[] { "src=\"viewer.mjs\"", "web/viewer.mjs" }); //$NON-NLS-1$ //$NON-NLS-2$

    /** The policy meta of the dist (one element, on several lines). */
    static final Pattern POLICY_META = Pattern.compile("<meta\\s+http-equiv=\"Content-Security-Policy\"[^>]*>", //$NON-NLS-1$
            Pattern.CASE_INSENSITIVE);

    /** Where the data block and the script of the application go: after the title of the dist. */
    static final String SCRIPT_ANCHOR = "</title>"; //$NON-NLS-1$

    /** The locales of pdf.js the six desktop catalogs map to, by language. */
    static final List<String> LOCALES = List.of("en-US", "pt-BR", "es-AR", "de", "fr", "it"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$

    private PdfJsPage() {
    }

    /**
     * The options of the page.
     *
     * @param base      absolute URL of the {@code pdfjs/} route, ending with {@code /}
     * @param file      absolute URL of the item ({@code item/<stamp>})
     * @param stamp     stamp of the input, echoed by the page in its calls
     * @param locale    locale of pdf.js ({@link #localeOf})
     * @param dark      whether the frame of the viewer is dark (the pages are shown as they are)
     * @param terms     terms to highlight, in order
     * @param toolbar   whether the toolbar of pdf.js is shown
     * @param minChrome oldest Chromium engine accepted
     */
    public record Config(String base, String file, long stamp, String locale, boolean dark, List<String> terms,
            boolean toolbar, int minChrome) {

        public Config {
            terms = terms == null ? List.of() : List.copyOf(terms);
        }
    }

    /** {@code viewer.html} of the dist, from the class path of this bundle. */
    public static String viewerHtml() throws IOException {
        try (InputStream in = PdfJsPage.class.getResourceAsStream(VIEWER_HTML)) {
            if (in == null) {
                throw new IOException("The pdf.js viewer page is missing: " + VIEWER_HTML); //$NON-NLS-1$
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /**
     * The page of {@code config}, from {@code viewerHtml}.
     *
     * @param scriptUrl absolute URL of {@value #SCRIPT}
     * @param styleUrl  absolute URL of {@value #STYLE}
     * @throws IllegalStateException when {@code viewerHtml} lacks a reference
     *                               or the anchor the page depends on (another
     *                               version of the dist)
     */
    public static byte[] assemble(String viewerHtml, Config config, String scriptUrl, String styleUrl) {
        String page = viewerHtml;
        Matcher policy = POLICY_META.matcher(page);
        if (!policy.find()) {
            throw new IllegalStateException("No policy meta in the pdf.js viewer page"); //$NON-NLS-1$
        }
        page = page.substring(0, policy.start()) + page.substring(policy.end());
        for (String[] reference : REFERENCES) {
            String attribute = reference[0];
            int equals = attribute.indexOf('=');
            String absolute = attribute.substring(0, equals) + "=\"" + escapeAttribute(config.base() + reference[1]) //$NON-NLS-1$
                    + '"';
            page = replaceOnce(page, attribute, absolute);
            if (reference[1].equals("web/viewer.css")) { //$NON-NLS-1$
                page = replaceOnce(page, absolute,
                        absolute + " />\n    <link rel=\"stylesheet\" href=\"" + escapeAttribute(styleUrl) + '"'); //$NON-NLS-1$
            }
        }
        String block = "\n    <script type=\"application/json\" id=\"" + CONFIG_ID + "\">" + json(config) //$NON-NLS-1$ //$NON-NLS-2$
                + "</script>\n    <script src=\"" + escapeAttribute(scriptUrl) + "\"></script>"; //$NON-NLS-1$ //$NON-NLS-2$
        page = replaceOnce(page, SCRIPT_ANCHOR, SCRIPT_ANCHOR + block);
        return page.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * The options as JSON for the data block: strings escaped by
     * {@link BrowserShims#json}, which writes {@code <}, {@code >},
     * {@code &} and every non-ASCII character as {@code \\uXXXX}, so the block
     * can never close its element; the stamp as a string (above 2^53 a JSON
     * number loses digits in the page).
     */
    static String json(Config config) {
        StringBuilder out = new StringBuilder(256).append('{');
        out.append("\"base\":").append(BrowserShims.json(config.base())); //$NON-NLS-1$
        out.append(",\"file\":").append(BrowserShims.json(config.file())); //$NON-NLS-1$
        out.append(",\"stamp\":").append(BrowserShims.json(Long.toString(config.stamp()))); //$NON-NLS-1$
        out.append(",\"locale\":").append(BrowserShims.json(config.locale())); //$NON-NLS-1$
        out.append(",\"dark\":").append(config.dark()); //$NON-NLS-1$
        out.append(",\"toolbar\":").append(config.toolbar()); //$NON-NLS-1$
        out.append(",\"minChrome\":").append(config.minChrome()); //$NON-NLS-1$
        out.append(",\"terms\":["); //$NON-NLS-1$
        for (int i = 0; i < config.terms().size(); i++) {
            out.append(i == 0 ? "" : ",").append(BrowserShims.json(config.terms().get(i))); //$NON-NLS-1$ //$NON-NLS-2$
        }
        return out.append("]}").toString(); //$NON-NLS-1$
    }

    /**
     * The terms the page highlights: the highlight terms of the input, without
     * blanks and without the face locations of the similar faces filter
     * ({@link FaceOverlay#HIGHLIGHT_LOCATION}: image regions, not text; the
     * legacy viewer searched them too and found nothing), sorted for a stable
     * page.
     */
    public static List<String> terms(Collection<String> highlightTerms) {
        List<String> terms = new ArrayList<>();
        if (highlightTerms != null) {
            for (String term : highlightTerms) {
                if (term != null && !term.isBlank() && !term.startsWith(FaceOverlay.HIGHLIGHT_LOCATION)) {
                    terms.add(term);
                }
            }
        }
        terms.sort(null);
        return terms;
    }

    /**
     * The locale of pdf.js for a locale of the UI: the locales of the six
     * desktop catalogs (English, Brazilian Portuguese, Argentinian Spanish,
     * German, French and Italian) by their language, English otherwise.
     */
    public static String localeOf(Locale locale) {
        String language = locale == null ? "" : locale.getLanguage(); //$NON-NLS-1$
        switch (language) {
            case "pt": //$NON-NLS-1$
                return "pt-BR"; //$NON-NLS-1$
            case "es": //$NON-NLS-1$
                return "es-AR"; //$NON-NLS-1$
            case "de": //$NON-NLS-1$
            case "fr": //$NON-NLS-1$
            case "it": //$NON-NLS-1$
                return language;
            default:
                return "en-US"; //$NON-NLS-1$
        }
    }

    private static String replaceOnce(String text, String target, String replacement) {
        int at = text.indexOf(target);
        if (at < 0 || text.indexOf(target, at + target.length()) >= 0) {
            throw new IllegalStateException("The pdf.js viewer page must hold " + target + " exactly once"); //$NON-NLS-1$ //$NON-NLS-2$
        }
        return text.substring(0, at) + replacement + text.substring(at + target.length());
    }

    private static String escapeAttribute(String value) {
        return value.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$
    }
}
