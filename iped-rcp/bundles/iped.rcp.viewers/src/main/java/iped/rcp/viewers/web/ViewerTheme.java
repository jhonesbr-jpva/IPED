package iped.rcp.viewers.web;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.widgets.Control;

/**
 * The theme of the pages of the web viewers (task T128): the style sheet of the
 * class {@code ipedtheme}, a port of the legacy {@code UiUtil.getUIHtmlStyle},
 * which the legacy {@code HtmlViewer} set as the user style sheet of the
 * JavaFX {@code WebView} ({@code HtmlViewer.java:149}), and the empty page
 * shown between items ({@code UiUtil.getUIEmptyHtml}).
 *
 * <p>
 * Only the elements with the class {@code ipedtheme}, which the parsers and
 * viewers of IPED generate (the previews of PST and Win10 mail, the e-mail
 * viewers, the help), follow the theme; the rest of the evidence HTML is shown
 * as it is (FR-018). The colors are those of the e4 theme of the viewer
 * control: on a dark theme its background and foreground, and the link color
 * of the legacy dark theme ({@code Viewer.htmlLink} of {@code DarkTheme},
 * 200,200,255); on a light theme white and black and no link rule, as the
 * legacy light theme, which had none of those colors. The colors are written
 * as the legacy {@code UiUtil.getHexRGB} writes them, without zero padding:
 * black gives {@code #0}, which the engine drops as the JavaFX engine did, so
 * the light theme does not force the text color of those elements (parity).
 *
 * <p>
 * The style sheet comes from the template {@code ipedtheme.css} of this
 * bundle. Immutable; {@link #of(Control)} on the UI thread, the rest on any
 * thread.
 */
public final class ViewerTheme {

    /** Background of the light theme (legacy {@code UiUtil.getUIHtmlStyle} without {@code Viewer.background}). */
    static final RGB LIGHT_BACKGROUND = new RGB(255, 255, 255);
    /** Foreground of the light theme (legacy, without {@code Viewer.foreground}). */
    static final RGB LIGHT_FOREGROUND = new RGB(0, 0, 0);
    /** Link color of the dark theme ({@code Viewer.htmlLink} of the legacy {@code DarkTheme}). */
    static final RGB DARK_LINK = new RGB(200, 200, 255);

    static final String TEMPLATE = "ipedtheme.css"; //$NON-NLS-1$

    private static final String BACKGROUND_SLOT = "@BACKGROUND@"; //$NON-NLS-1$
    private static final String FOREGROUND_SLOT = "@FOREGROUND@"; //$NON-NLS-1$
    private static final String LINK_SLOT = "@LINK_RULE@"; //$NON-NLS-1$

    private static volatile String template;

    private final RGB background;
    private final RGB foreground;
    private final RGB link;

    private ViewerTheme(RGB background, RGB foreground, RGB link) {
        this.background = background;
        this.foreground = foreground;
        this.link = link;
    }

    /**
     * The theme of the viewer control {@code control}: its colors, which the e4
     * theme engine sets, decide between the dark and the light theme. UI
     * thread.
     */
    public static ViewerTheme of(Control control) {
        return of(control.getBackground().getRGB(), control.getForeground().getRGB());
    }

    /**
     * The theme of a viewer with these colors: dark when the background is dark
     * (perceived luminance below the middle, as the hex viewer decides), then
     * with these colors and the legacy dark link color; else the legacy light
     * theme.
     */
    public static ViewerTheme of(RGB background, RGB foreground) {
        Objects.requireNonNull(background, "background"); //$NON-NLS-1$
        Objects.requireNonNull(foreground, "foreground"); //$NON-NLS-1$
        if (isDark(background)) {
            return new ViewerTheme(background, foreground, DARK_LINK);
        }
        return light();
    }

    /** The legacy light theme: white, black, no link rule. */
    public static ViewerTheme light() {
        return new ViewerTheme(LIGHT_BACKGROUND, LIGHT_FOREGROUND, null);
    }

    /** Whether the theme is dark (the pdf.js page takes its {@code viewerCssTheme} from it, task T136). */
    public boolean isDark() {
        return link != null;
    }

    /** Background of the theme. */
    public RGB background() {
        return background;
    }

    /** Foreground of the theme. */
    public RGB foreground() {
        return foreground;
    }

    /**
     * The style sheet of the class {@code ipedtheme} (legacy
     * {@code UiUtil.getUIHtmlStyle} without its {@code data:,} prefix): the
     * template of this bundle with the colors of the theme.
     */
    public String css() {
        String linkRule = link == null ? "" //$NON-NLS-1$
                : " .ipedtheme a:link, a:visited {color:" + hex(link) + " !important;}"; //$NON-NLS-1$ //$NON-NLS-2$
        return template().replace(BACKGROUND_SLOT, hex(background)).replace(FOREGROUND_SLOT, hex(foreground))
                .replace(LINK_SLOT, linkRule);
    }

    /**
     * The empty page shown before an item is loaded and when nothing is shown
     * (legacy {@code UiUtil.getUIEmptyHtml}): the body has the background of a
     * dark theme, nothing on the light theme.
     */
    public String emptyPage() {
        StringBuilder page = new StringBuilder("<html><body style=\""); //$NON-NLS-1$
        if (isDark()) {
            page.append("background-color:").append(hex(background)).append(';'); //$NON-NLS-1$
        }
        return page.append("\"></body></html>").toString(); //$NON-NLS-1$
    }

    /**
     * {@code rgb} as the legacy {@code UiUtil.getHexRGB} writes a color:
     * {@code #} and the hexadecimal digits of the 24-bit value, without zero
     * padding. Also the colors of the audio card of task T134.
     */
    public static String hex(RGB rgb) {
        return "#" + Integer.toHexString(((rgb.red & 0xff) << 16) | ((rgb.green & 0xff) << 8) | (rgb.blue & 0xff)); //$NON-NLS-1$
    }

    /** Whether {@code rgb} is a dark background: perceived luminance below the middle. */
    static boolean isDark(RGB rgb) {
        return (0.299 * rgb.red + 0.587 * rgb.green + 0.114 * rgb.blue) < 128;
    }

    /** The template without its leading comment. */
    static String template() {
        String cached = template;
        if (cached == null) {
            String text = readResource(TEMPLATE);
            int end = text.startsWith("/*") ? text.indexOf("*/") : -1; //$NON-NLS-1$ //$NON-NLS-2$
            cached = (end >= 0 ? text.substring(end + 2) : text).strip();
            template = cached;
        }
        return cached;
    }

    /** A text resource of the folder of the web resources of this bundle, in UTF-8. */
    static String readResource(String name) {
        try (InputStream in = ViewerTheme.class.getResourceAsStream(ContentServer.RESOURCE_FOLDER + name)) {
            if (in == null) {
                throw new IllegalStateException("Web resource missing from the bundle: " + name); //$NON-NLS-1$
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Web resource unreadable: " + name, e); //$NON-NLS-1$
        }
    }
}
