package iped.rcp.viewers.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;

import javax.swing.UIManager;

import org.eclipse.swt.graphics.RGB;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import iped.utils.UiUtil;

/**
 * T128 (2/2) — the {@code .ipedtheme} rule and the empty page of the web
 * viewers against the legacy oracle, {@code UiUtil.getUIHtmlStyle} and
 * {@code UiUtil.getUIEmptyHtml} with the {@code Viewer.*} colors of the
 * legacy themes in the {@code UIManager} of this JVM (the light theme has
 * none; the dark one has {@code Viewer.background}, {@code Viewer.foreground}
 * and {@code Viewer.htmlLink}): the same text, color for color, including the
 * unpadded hexadecimal of {@code UiUtil.getHexRGB} (black is {@code #0}). The
 * dark theme of the RCP gives its own colors, with the link color of the
 * legacy dark theme. The {@code UIManager} keys are put back after each test.
 */
class ViewerThemeTest {

    private static final String[] KEYS = { "Viewer.background", "Viewer.foreground", "Viewer.htmlLink" };

    private final Object[] saved = new Object[KEYS.length];

    @BeforeEach
    void saveTheLegacyColors() {
        for (int i = 0; i < KEYS.length; i++) {
            saved[i] = UIManager.get(KEYS[i]);
            UIManager.put(KEYS[i], null);
        }
    }

    @AfterEach
    void restoreTheLegacyColors() {
        for (int i = 0; i < KEYS.length; i++) {
            UIManager.put(KEYS[i], saved[i]);
        }
    }

    @Test
    void theLightThemeIsTheLegacyLightTheme() {
        ViewerTheme light = ViewerTheme.of(new RGB(240, 240, 240), new RGB(0, 0, 0));
        assertFalse(light.isDark());
        assertEquals(UiUtil.getUIHtmlStyle(), "data:," + light.css(), "the legacy user style sheet without data:,");
        assertEquals(".ipedtheme { background-color:#ffffff !important;color:#0 !important;}", light.css());
        assertEquals(UiUtil.getUIEmptyHtml(), light.emptyPage());
        assertEquals(light.css(), ViewerTheme.light().css());
    }

    @Test
    void theDarkThemeHasItsColorsAndTheLegacyLinkColor() {
        RGB background = new RGB(43, 43, 43);
        RGB foreground = new RGB(221, 221, 221);
        ViewerTheme dark = ViewerTheme.of(background, foreground);
        assertTrue(dark.isDark());
        UIManager.put("Viewer.background", new Color(43, 43, 43));
        UIManager.put("Viewer.foreground", new Color(221, 221, 221));
        UIManager.put("Viewer.htmlLink", new Color(200, 200, 255));
        assertEquals(UiUtil.getUIHtmlStyle(), "data:," + dark.css());
        assertEquals(UiUtil.getUIEmptyHtml(), dark.emptyPage());
        assertEquals(".ipedtheme { background-color:#2b2b2b !important;color:#dddddd !important;}"
                + " .ipedtheme a:link, a:visited {color:#c8c8ff !important;}", dark.css());
    }

    @Test
    void theColorsAreWrittenAsTheLegacyWritesThem() {
        assertEquals("#0", ViewerTheme.hex(new RGB(0, 0, 0)));
        assertEquals("#f0f0f", ViewerTheme.hex(new RGB(0, 240, 240)), "unpadded, as UiUtil.getHexRGB");
        assertEquals("#1d262f", ViewerTheme.hex(new RGB(29, 38, 47)), "the background of the legacy DarkTheme");
        for (RGB rgb : new RGB[] { new RGB(0, 0, 0), new RGB(1, 2, 3), new RGB(255, 128, 7) }) {
            assertEquals(UiUtil.getHexRGB(new Color(rgb.red, rgb.green, rgb.blue)), ViewerTheme.hex(rgb));
        }
    }
}
