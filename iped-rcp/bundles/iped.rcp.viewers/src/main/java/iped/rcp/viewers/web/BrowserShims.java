package iped.rcp.viewers.web;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.browser.BrowserFunction;
import org.eclipse.swt.browser.ProgressAdapter;
import org.eclipse.swt.browser.ProgressEvent;
import org.eclipse.swt.widgets.Display;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.viewers.spi.HitNavigator;

/**
 * What the application puts into the pages of the web viewers and the bridges
 * between them and Java (task T128; research R15.4 to R15.6):
 * <ul>
 * <li>the head injection ({@link #headInjection(Page)}), which
 * {@link WebPageAssembler} puts after the meta charset of a page: one script
 * element with the options of the page ({@code window.__ipedConfig}), the shim
 * of {@code ipedshim.js} (the user agent with {@code " JavaFX"}, before the
 * scripts of the page; the {@code app}/{@code msgApp} objects; a no-op
 * {@code window.close}; the policy violations handed to Java), the highlight
 * and hit navigation of {@code ipedhighlight.js} (a port of
 * {@code HtmlViewer.java:341-614}) and, when the viewer gives it, the keyboard
 * shim of {@code ipedkeys.js} ({@link BrowserKeyForwarder}), then a style
 * element with the {@code .ipedtheme} rule of {@link ViewerTheme};</li>
 * <li>the {@code BrowserFunction}s behind {@code app} and {@code msgApp}
 * ({@link #installBridge}: {@code __ipedOpen}, {@code __ipedCheck},
 * {@code __ipedCheckedOf}, {@code __ipedOpenExternal},
 * {@code __ipedSelectMsg}, {@code __ipedSelectedOf}), and the report of the
 * policy violations ({@code __ipedViolation}, logged at DEBUG, installed by
 * {@link BrowserFactory} on every browser);</li>
 * <li>the hit navigation of a page as a {@link HitNavigator} ({@link #hits}),
 * which drives {@code window.__ipedHL} with {@code execute} and gets the
 * position back through {@code __ipedHits}.</li>
 * </ul>
 * The page scripts call the {@code BrowserFunction}s only from events: on Edge
 * they do not exist yet while the inline scripts run (spike S1). The Java side
 * of a {@code BrowserFunction} runs on the UI thread, inside the call of the
 * page: it only records and answers from Java state, and leaves the rest to
 * {@code Display.asyncExec}; it never calls {@code evaluate} (deadlock on
 * Edge). The resources are ASCII and hold no closing script tag (checked when
 * they are read), and every value of the options is written as JSON with
 * {@code <}, {@code >}, {@code &} and every character above ASCII escaped, so
 * the injection stays ASCII and inside its script element.
 */
public final class BrowserShims {

    private static final Logger LOGGER = LoggerFactory.getLogger(BrowserShims.class);

    /** Resource of the shim: user agent, {@code app}/{@code msgApp}, {@code window.close}, violations. */
    static final String SHIM = "ipedshim.js"; //$NON-NLS-1$
    /** Resource of the highlight and hit navigation. */
    static final String HIGHLIGHT = "ipedhighlight.js"; //$NON-NLS-1$
    /** Resource of the keyboard shim. */
    static final String KEYS = "ipedkeys.js"; //$NON-NLS-1$

    /** {@code BrowserFunction} of {@code app.open}. */
    public static final String OPEN_FUNCTION = "__ipedOpen"; //$NON-NLS-1$
    /** {@code BrowserFunction} of {@code app.check}. */
    public static final String CHECK_FUNCTION = "__ipedCheck"; //$NON-NLS-1$
    /** {@code BrowserFunction} of {@code app.isChecked}. */
    public static final String CHECKED_OF_FUNCTION = "__ipedCheckedOf"; //$NON-NLS-1$
    /** {@code BrowserFunction} of {@code app.openExternal}. */
    public static final String OPEN_EXTERNAL_FUNCTION = "__ipedOpenExternal"; //$NON-NLS-1$
    /** {@code BrowserFunction} of {@code msgApp.selectMessage}. */
    public static final String SELECT_MESSAGE_FUNCTION = "__ipedSelectMsg"; //$NON-NLS-1$
    /** {@code BrowserFunction} of {@code msgApp.isSelected}. */
    public static final String SELECTED_OF_FUNCTION = "__ipedSelectedOf"; //$NON-NLS-1$
    /** {@code BrowserFunction} of the policy violations of a page. */
    public static final String VIOLATION_FUNCTION = "__ipedViolation"; //$NON-NLS-1$
    /** {@code BrowserFunction} of the hit position of a page. */
    public static final String HITS_FUNCTION = "__ipedHits"; //$NON-NLS-1$

    private static final Map<String, String> RESOURCES = new ConcurrentHashMap<>();
    private static final String HITS_KEY = "iped.rcp.viewers.web.hits"; //$NON-NLS-1$

    private BrowserShims() {
    }

    // ------------------------------------------------------------------
    // head injection

    /**
     * The options of the head injection of one page; immutable, each method
     * gives a new instance.
     */
    public static final class Page {

        private final String nonce;
        private final boolean app;
        private final boolean msgApp;
        private final List<String> terms;
        private final String scrollId;
        private final String scrollName;
        private final ViewerTheme theme;
        private final String keyConfig;

        private Page(String nonce, boolean app, boolean msgApp, List<String> terms, String scrollId,
                String scrollName, ViewerTheme theme, String keyConfig) {
            this.nonce = nonce;
            this.app = app;
            this.msgApp = msgApp;
            this.terms = terms;
            this.scrollId = scrollId;
            this.scrollName = scrollName;
            this.theme = theme;
            this.keyConfig = keyConfig;
        }

        /**
         * A page whose policy runs the scripts of the application by the
         * {@code nonce} ({@link ContentServer#cspWithoutPageScripts}), or by
         * {@code 'unsafe-inline'} when {@code nonce} is {@code null}
         * ({@link ContentServer#CSP_WITH_PAGE_SCRIPTS}).
         */
        public static Page of(String nonce) {
            if (nonce != null && !nonce.matches("[A-Za-z0-9_\\-+/=]{8,128}")) { //$NON-NLS-1$
                throw new IllegalArgumentException("Not a nonce: " + nonce); //$NON-NLS-1$
            }
            return new Page(nonce, false, false, List.of(), null, null, null, null);
        }

        /** With {@code window.app} (open, check, isChecked, openExternal; legacy {@code HtmlViewer} and {@code HtmlLinkViewer}). */
        public Page withApp() {
            return new Page(nonce, true, msgApp, terms, scrollId, scrollName, theme, keyConfig);
        }

        /** With {@code window.msgApp} (selectMessage, isSelected; legacy {@code HtmlLinkViewer.MessageHandler}). */
        public Page withMsgApp() {
            return new Page(nonce, app, true, terms, scrollId, scrollName, theme, keyConfig);
        }

        /** Highlighting {@code highlightTerms}, in this order (the first wins a tie, as in the legacy). */
        public Page withTerms(Collection<String> highlightTerms) {
            return new Page(nonce, app, msgApp, highlightTerms == null ? List.of() : List.copyOf(highlightTerms),
                    scrollId, scrollName, theme, keyConfig);
        }

        /** Scrolling to the element of this id once loaded (legacy {@code setElementIDToScroll}). */
        public Page withScrollToId(String id) {
            return new Page(nonce, app, msgApp, terms, id, null, theme, keyConfig);
        }

        /** Scrolling to the first element of this name once loaded (legacy {@code setElementNameToScroll}). */
        public Page withScrollToName(String name) {
            return new Page(nonce, app, msgApp, terms, null, name, theme, keyConfig);
        }

        /** With the {@code .ipedtheme} rule of {@code viewerTheme}. */
        public Page withTheme(ViewerTheme viewerTheme) {
            return new Page(nonce, app, msgApp, terms, scrollId, scrollName, viewerTheme, keyConfig);
        }

        /**
         * With the keyboard shim and the key configuration of
         * {@link BrowserKeyForwarder#keyConfig()} ({@code null}: without it;
         * the forwarder then installs it after the page loads).
         */
        public Page withKeys(String config) {
            return new Page(nonce, app, msgApp, terms, scrollId, scrollName, theme, config);
        }
    }

    /**
     * The head injection of a page with the options {@code page}: ASCII, for
     * {@link WebPageAssembler}.
     */
    public static String headInjection(Page page) {
        StringBuilder html = new StringBuilder(16 * 1024);
        html.append("<script"); //$NON-NLS-1$
        if (page.nonce != null) {
            html.append(" nonce=\"").append(page.nonce).append('"'); //$NON-NLS-1$
        }
        html.append(">window.__ipedConfig=").append(config(page)).append(";\n"); //$NON-NLS-1$
        if (page.keyConfig != null) {
            html.append("window.__ipedKeyConfig=").append(page.keyConfig).append(";\n"); //$NON-NLS-1$
        }
        html.append(resource(SHIM)).append('\n').append(resource(HIGHLIGHT)).append('\n');
        if (page.keyConfig != null) {
            html.append(resource(KEYS)).append('\n');
        }
        html.append("</script>"); //$NON-NLS-1$
        if (page.theme != null) {
            html.append("<style>").append(page.theme.css()).append("</style>"); //$NON-NLS-1$ //$NON-NLS-2$
        }
        return html.toString();
    }

    /** The options of a page as the JSON of {@code window.__ipedConfig}. */
    static String config(Page page) {
        StringBuilder json = new StringBuilder("{\"app\":").append(page.app) //$NON-NLS-1$
                .append(",\"msgApp\":").append(page.msgApp) //$NON-NLS-1$
                .append(",\"highlight\":{\"terms\":["); //$NON-NLS-1$
        for (int i = 0; i < page.terms.size(); i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append(json(page.terms.get(i)));
        }
        return json.append("],\"scrollId\":").append(json(page.scrollId)) //$NON-NLS-1$
                .append(",\"scrollName\":").append(json(page.scrollName)).append("}}").toString(); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * {@code value} as a JSON string ({@code null} as {@code null}) that is
     * ASCII and safe inside a script element of HTML: quotes, backslashes,
     * control characters, {@code <}, {@code >}, {@code &}, U+2028, U+2029 and
     * every character above ASCII written as {@code \}{@code uXXXX}.
     */
    public static String json(String value) {
        if (value == null) {
            return "null"; //$NON-NLS-1$
        }
        StringBuilder out = new StringBuilder(value.length() + 2).append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"':
                    out.append("\\\""); //$NON-NLS-1$
                    break;
                case '\\':
                    out.append("\\\\"); //$NON-NLS-1$
                    break;
                case '\n':
                    out.append("\\n"); //$NON-NLS-1$
                    break;
                case '\r':
                    out.append("\\r"); //$NON-NLS-1$
                    break;
                case '\t':
                    out.append("\\t"); //$NON-NLS-1$
                    break;
                default:
                    if (c < 0x20 || c > 0x7e || c == '<' || c == '>' || c == '&' || c == '\'') {
                        out.append(String.format(Locale.ROOT, "\\u%04x", (int) c)); //$NON-NLS-1$
                    } else {
                        out.append(c);
                    }
            }
        }
        return out.append('"').toString();
    }

    /**
     * A web resource of this bundle ({@code iped/rcp/viewers/web/}), read once:
     * it must be ASCII and hold no closing script tag, since it goes inline
     * into a script element.
     */
    static String resource(String name) {
        return RESOURCES.computeIfAbsent(name, key -> {
            String text = ViewerTheme.readResource(key);
            for (int i = 0; i < text.length(); i++) {
                if (text.charAt(i) > 0x7f) {
                    throw new IllegalStateException("Web resource " + key + " is not ASCII at index " + i); //$NON-NLS-1$ //$NON-NLS-2$
                }
            }
            if (text.toLowerCase(Locale.ROOT).contains("</script")) { //$NON-NLS-1$
                throw new IllegalStateException("Web resource " + key + " closes its script element"); //$NON-NLS-1$ //$NON-NLS-2$
            }
            return text;
        });
    }

    // ------------------------------------------------------------------
    // bridges

    /**
     * The Java side of {@code window.app} and {@code window.msgApp} of a page
     * (legacy {@code HtmlViewer.FileHandler}, {@code HtmlLinkViewer.AttachmentHandler}
     * and {@code HtmlLinkViewer.MessageHandler}): each method gets the
     * arguments of the page (strings, numbers as {@code Double}, booleans,
     * {@code null}, arrays as {@code Object[]}) and answers a value for the page,
     * or {@code null}. They run on the UI thread, inside the call of the page:
     * they only record, answer from Java state and post the rest with
     * {@code Display.asyncExec}; never {@code evaluate}. The defaults answer
     * {@code null}.
     */
    public interface PageBridge {

        /** {@code app.open(...)}: an attachment by query or index (legacy {@code open}). */
        default Object open(Object[] arguments) {
            return null;
        }

        /** {@code app.check(query, checked)}: the bookmark check box of an attachment. */
        default Object check(Object[] arguments) {
            return null;
        }

        /** {@code app.isChecked(hash)}: whether an attachment is checked. */
        default Object checkedOf(Object[] arguments) {
            return null;
        }

        /** {@code app.openExternal()}: the shown item opened outside (legacy {@code FileHandler.openExternal}). */
        default Object openExternal(Object[] arguments) {
            return null;
        }

        /** {@code msgApp.selectMessage(id, selected)}: a message of a chat selected or not. */
        default Object selectMessage(Object[] arguments) {
            return null;
        }

        /** {@code msgApp.isSelected(id)}: whether a message of a chat is selected. */
        default Object selectedOf(Object[] arguments) {
            return null;
        }
    }

    /**
     * Registers on {@code browser} the {@code BrowserFunction}s behind
     * {@code app} and {@code msgApp}, answered by {@code bridge}. SWT
     * re-injects them into every page the browser shows and disposes them with
     * it. UI thread.
     */
    public static void installBridge(Browser browser, PageBridge bridge) {
        function(browser, OPEN_FUNCTION, bridge::open);
        function(browser, CHECK_FUNCTION, bridge::check);
        function(browser, CHECKED_OF_FUNCTION, bridge::checkedOf);
        function(browser, OPEN_EXTERNAL_FUNCTION, bridge::openExternal);
        function(browser, SELECT_MESSAGE_FUNCTION, bridge::selectMessage);
        function(browser, SELECTED_OF_FUNCTION, bridge::selectedOf);
    }

    /**
     * The report of the policy violations of the pages of {@code browser}
     * ({@code __ipedViolation}, logged at DEBUG without the token of the
     * delivery), with a flush of the queue of the page once it loaded.
     * {@link BrowserFactory} installs it on every browser. UI thread.
     */
    static void installViolationReport(Browser browser) {
        function(browser, VIOLATION_FUNCTION, arguments -> {
            String line = arguments.length > 0 ? String.valueOf(arguments[0]) : ""; //$NON-NLS-1$
            LOGGER.debug("Blocked by the policy of the page: {}", ContentServer.redact(line)); //$NON-NLS-1$
            return null;
        });
        browser.addProgressListener(new ProgressAdapter() {
            @Override
            public void completed(ProgressEvent event) {
                if (!browser.isDisposed()) {
                    browser.execute("if(window.__ipedFlushViolations){window.__ipedFlushViolations();}"); //$NON-NLS-1$
                }
            }
        });
    }

    private static void function(Browser browser, String name, Function<Object[], Object> handler) {
        new BrowserFunction(browser, name) {
            @Override
            public Object function(Object[] arguments) {
                try {
                    return handler.apply(arguments == null ? new Object[0] : arguments);
                } catch (RuntimeException e) {
                    LOGGER.warn("Bridge function {} of a web page failed", name, e); //$NON-NLS-1$
                    return null;
                }
            }
        };
    }

    // ------------------------------------------------------------------
    // hit navigation

    /**
     * The hit navigation of the pages {@code surface} shows (the query hits
     * the head injection highlighted, and the in-viewer search): previous/next
     * without wrapping (legacy {@code scrollToNextHit(forward)}), the search
     * of one term and its previous/next with wrapping and the "N/M" position.
     * A degraded surface has no hits. UI thread.
     */
    public static HitNavigator hits(WebSurface surface) {
        Browser browser = surface.browser();
        if (browser == null || browser.isDisposed()) {
            return new PageHits(null);
        }
        Object existing = browser.getData(HITS_KEY);
        if (existing instanceof PageHits hits) {
            return hits;
        }
        PageHits hits = new PageHits(browser);
        browser.setData(HITS_KEY, hits);
        function(browser, HITS_FUNCTION, hits::reported);
        return hits;
    }

    /** The hit navigation of one browser over {@code window.__ipedHL}. */
    static final class PageHits implements HitNavigator {

        private final Browser browser;
        private SearchHits listener;

        PageHits(Browser browser) {
            this.browser = browser;
        }

        @Override
        public int support() {
            return SUPPORT_QUERY_HITS;
        }

        @Override
        public void next(boolean forward) {
            listener = null;
            execute("window.__ipedHL.next(" + forward + ",false);"); //$NON-NLS-1$ //$NON-NLS-2$
        }

        @Override
        public void search(String term, SearchHits searchListener) {
            listener = searchListener;
            if (!execute("window.__ipedHL.search(" + json(term == null ? "" : term) + ");")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                searchListener.update(-1, -1);
            }
        }

        @Override
        public void nextSearchHit(boolean forward, SearchHits searchListener) {
            listener = searchListener;
            execute("window.__ipedHL.next(" + forward + ",true);"); //$NON-NLS-1$ //$NON-NLS-2$
        }

        private boolean execute(String call) {
            if (browser == null || browser.isDisposed()) {
                return false;
            }
            return browser.execute("if(window.__ipedHL){" + call + "}"); //$NON-NLS-1$ //$NON-NLS-2$
        }

        /** {@code __ipedHits(current, total)}: posts the position to the listener of the last search call. */
        Object reported(Object[] arguments) {
            SearchHits target = listener;
            if (target == null || browser == null || arguments.length < 2) {
                return null;
            }
            int current = arguments[0] instanceof Number number ? number.intValue() : 0;
            int total = arguments[1] instanceof Number number ? number.intValue() : 0;
            Display display = browser.getDisplay();
            display.asyncExec(() -> {
                if (!browser.isDisposed() && listener == target) {
                    target.update(current, total);
                }
            });
            return null;
        }
    }

    /** The names of the {@code BrowserFunction}s of {@link #installBridge}, in order. */
    static List<String> bridgeFunctions() {
        return List.of(OPEN_FUNCTION, CHECK_FUNCTION, CHECKED_OF_FUNCTION, OPEN_EXTERNAL_FUNCTION,
                SELECT_MESSAGE_FUNCTION, SELECTED_OF_FUNCTION);
    }
}
