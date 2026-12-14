package iped.rcp.viewers.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Locale;

import org.eclipse.swt.graphics.RGB;
import org.junit.jupiter.api.Test;

import iped.rcp.viewers.web.BrowserShims.Page;

/**
 * T128 (2/2; research R15.4 to R15.6) — the head injection of the web viewers,
 * headless: one script element (with the nonce of the policy of the page when
 * it has one) holding the options of the page and, in this order, the shim
 * (user agent, {@code app}/{@code msgApp}, {@code window.close}, violations),
 * the highlight and, only when the viewer gives the key configuration, the
 * keyboard shim; then the {@code .ipedtheme} style. The options are JSON
 * escaped so the injection stays ASCII and cannot close its script element,
 * whatever the terms of the query; the resources are ASCII and close no script
 * element. The pages at work are the SWTBot {@code WebContentSafetyTest}.
 */
class BrowserShimsTest {

    private static final String NONCE = "AbCdEfGhIjKlMnOpQrStUv";

    @Test
    void theInjectionHoldsTheOptionsThenTheShimThenTheHighlight() {
        String injection = BrowserShims.headInjection(Page.of(NONCE).withApp().withTerms(List.of("iped", "evid\u00eancia"))
                .withScrollToId("msg-12"));
        assertTrue(injection.startsWith("<script nonce=\"" + NONCE + "\">window.__ipedConfig={\"app\":true,\"msgApp\":false,"
                + "\"highlight\":{\"terms\":[\"iped\",\"evid\\u00eancia\"],\"scrollId\":\"msg-12\",\"scrollName\":null}};"),
                injection.substring(0, 200));
        int shim = injection.indexOf(BrowserShims.resource(BrowserShims.SHIM));
        int highlight = injection.indexOf(BrowserShims.resource(BrowserShims.HIGHLIGHT));
        assertTrue(shim > 0 && highlight > shim, "the shim first, so the user agent changes before any script of the page");
        assertFalse(injection.contains("__ipedKeyConfig"), "no keyboard shim without its configuration");
        assertTrue(injection.endsWith("</script>"), "no style without a theme");
        assertEquals(1, count(injection, "<script"));
        assertEquals(1, count(injection, "</script"));
        assertAscii(injection);
    }

    @Test
    void thePageScriptPolicyGetsNoNonceAndTheKeysAndTheThemeComeWhenGiven() {
        String keys = "[{\"id\":\"M1+B\",\"ctrl\":true,\"alt\":false,\"shift\":false,\"meta\":false,\"key\":\"b\"}]";
        String injection = BrowserShims.headInjection(Page.of(null).withApp().withMsgApp().withKeys(keys)
                .withTheme(ViewerTheme.of(new RGB(43, 43, 43), new RGB(221, 221, 221))));
        assertTrue(injection.startsWith("<script>window.__ipedConfig={\"app\":true,\"msgApp\":true,"), injection);
        assertTrue(injection.contains("window.__ipedKeyConfig=" + keys + ";"));
        assertTrue(injection.indexOf(BrowserShims.resource(BrowserShims.KEYS)) > injection
                .indexOf(BrowserShims.resource(BrowserShims.HIGHLIGHT)));
        assertTrue(injection.endsWith("</script><style>.ipedtheme { background-color:#2b2b2b !important;color:#dddddd"
                + " !important;} .ipedtheme a:link, a:visited {color:#c8c8ff !important;}</style>"), injection);
    }

    @Test
    void noTermOfTheQueryClosesTheScriptElement() {
        String injection = BrowserShims.headInjection(Page.of(NONCE).withTerms(List.of("</script><script>alert(1)</script>",
                "a\"b'c\\d", "\u2028x\u2029", "<!--")).withScrollToName("n</script>"));
        assertEquals(1, count(injection, "</script"), "only the end of the element");
        assertFalse(injection.contains("<!--"));
        assertTrue(injection.contains("\"\\u003c/script\\u003e\\u003cscript\\u003ealert(1)\\u003c/script\\u003e\""));
        assertTrue(injection.contains("\"a\\\"b\\u0027c\\\\d\""));
        assertTrue(injection.contains("\"\\u2028x\\u2029\""));
        assertAscii(injection);
        assertEquals("null", BrowserShims.json(null));
        assertEquals("\"\\n\\r\\t\\u0001\\u007f\\u00e9\"", BrowserShims.json("\n\r\t\u0001\u007f\u00e9"));
    }

    @Test
    void theResourcesAreAsciiAndCloseNoScriptElement() {
        for (String name : List.of(BrowserShims.SHIM, BrowserShims.HIGHLIGHT, BrowserShims.KEYS)) {
            String text = BrowserShims.resource(name);
            assertAscii(text);
            assertFalse(text.toLowerCase(Locale.ROOT).contains("</script"), name);
        }
        assertTrue(BrowserShims.resource(BrowserShims.SHIM).contains("' JavaFX'"), "the user agent of chat.js");
        assertTrue(BrowserShims.resource(BrowserShims.HIGHLIGHT).contains("'ipedHit-'"), "the legacy ids of the hits");
        assertTrue(BrowserShims.resource(BrowserShims.HIGHLIGHT).contains("color:#2F3603; background-color:#FDFE2D"),
                "the legacy hit style (HtmlViewer.java:47)");
        assertTrue(BrowserShims.resource(BrowserShims.HIGHLIGHT).contains("color:#2F0201; background-color:#F79131"),
                "the legacy selected style (HtmlViewer.java:48)");
        assertEquals(List.of("__ipedOpen", "__ipedCheck", "__ipedCheckedOf", "__ipedOpenExternal", "__ipedSelectMsg",
                "__ipedSelectedOf"), BrowserShims.bridgeFunctions(), "the names of research R15.5");
    }

    @Test
    void aNonceIsAPlainToken() {
        assertThrows(IllegalArgumentException.class, () -> Page.of("\" onload=\"alert(1)"));
        assertThrows(IllegalArgumentException.class, () -> Page.of("short"));
        Page.of(ContentServer.newNonce());
    }

    private static void assertAscii(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) > 0x7f) {
                throw new AssertionError("not ASCII at " + i + ": " + text.substring(Math.max(0, i - 20), i + 1));
            }
        }
    }

    private static int count(String text, String part) {
        int count = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1)) {
            count++;
        }
        return count;
    }
}
