package iped.rcp.viewers.html;

import java.io.IOException;
import java.io.InputStream;
import java.util.Base64;

import org.eclipse.swt.graphics.RGB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemReader;
import iped.engine.Version;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.core.i18n.Messages;
import iped.rcp.viewers.part.ViewerIcons;
import iped.rcp.viewers.web.ViewerTheme;
import iped.utils.SimpleHTMLEncoder;

/**
 * The page of the audio viewer (task T134, inventory VW-04): a port of the
 * legacy {@code AudioViewer.generatePreview} ({@code AudioViewer.java:121-254})
 * without AWT. A card with the play button, the title of the transcription
 * with its confidence, the duration and the type of the item, then the
 * transcription, or the legacy "no transcription" text; the play button calls
 * {@code app.open('hash:<hash>')}, which opens the item in the program of the
 * system (there is no player in the viewer, as in the legacy).
 *
 * <p>
 * The colors are those of the legacy, from the theme of the viewer: the legacy
 * read {@code Viewer.background} and {@code Viewer.foreground} of the Swing
 * look and feel, which only the dark themes set; here the dark theme of the
 * viewer gives them ({@link ViewerTheme#isDark()}) and the light theme leaves
 * them unset, with the legacy colors of the cells and the black border. The
 * play icon is the legacy art ({@code /iped/viewers/res/play.png}), sent as it
 * is in the file (the legacy decoded and encoded it again with ImageIO; the
 * pixels are the same). No widget nor type of the Eclipse workbench: the
 * parity harness runs it in a plain JVM.
 */
public final class AudioCard {

    private static final Logger LOGGER = LoggerFactory.getLogger(AudioCard.class);

    /** The transcription of the item (legacy {@code transcriptionAttr}). */
    static final String TRANSCRIPTION_ATTR = ExtraProperties.TRANSCRIPT_ATTR;
    /** The confidence of the transcription (legacy {@code transcriptionConfidenceAttr}). */
    static final String CONFIDENCE_ATTR = ExtraProperties.CONFIDENCE_ATTR;
    /** The duration of the audio (legacy {@code audioDurationAttr}). */
    static final String DURATION_ATTR = ExtraProperties.AUDIO_META_PREFIX + "xmpDM:duration"; //$NON-NLS-1$

    /** Catalog of the legacy texts of the viewers. */
    static final String VIEWER_BUNDLE = "iped-viewer-messages"; //$NON-NLS-1$

    /** The play icon of the legacy viewer. */
    static final String PLAY_ICON = ViewerIcons.VIEWER_RES_PATH + "play.png"; //$NON-NLS-1$

    /** {@code java.awt.Color.gray}, mixed into the colors of the cells (legacy). */
    private static final RGB GRAY = new RGB(128, 128, 128);
    /** The colors of the cells without a viewer color (legacy {@code 0xD0D0D0} and {@code 0xF4F4F4}). */
    private static final RGB CELL_HEAD = new RGB(0xD0, 0xD0, 0xD0);
    private static final RGB CELL_BODY = new RGB(0xF4, 0xF4, 0xF4);

    private static volatile String playIcon;

    private AudioCard() {
    }

    /**
     * The page of {@code item} with the colors of {@code theme} and the play
     * icon {@code playIconBase64} (the PNG in base 64).
     */
    public static String html(IItemReader item, ViewerTheme theme, String playIconBase64) {
        String transcription = item.getMetadata().get(TRANSCRIPTION_ATTR);

        String strConfidence = null;
        if (transcription != null) {
            String conf = item.getMetadata().get(CONFIDENCE_ATTR);
            if (conf != null && !conf.isBlank()) {
                try {
                    double c = Double.parseDouble(conf);
                    strConfidence = String.format("%.0f%%", c * 100); //$NON-NLS-1$
                } catch (Exception e) {
                    LOGGER.debug("Unreadable transcription confidence '{}': {}", conf, e.toString()); //$NON-NLS-1$
                }
            }
        }

        String strDuration = null;
        String duration = item.getMetadata().get(DURATION_ATTR);
        if (duration != null && !duration.isBlank()) {
            try {
                double d = Double.parseDouble(duration);
                int seconds = (int) d;
                if (seconds > 0) {
                    int h = seconds / 3600;
                    int m = seconds % 3600 / 60;
                    int s = seconds % 60;
                    if (h > 0) {
                        strDuration = String.format("%dh %dm %ds", h, m, s); //$NON-NLS-1$
                    } else if (m > 0) {
                        strDuration = String.format("%dm %ds", m, s); //$NON-NLS-1$
                    } else {
                        strDuration = String.format("%ds", s); //$NON-NLS-1$
                    }
                }
            } catch (Exception e) {
                LOGGER.debug("Unreadable audio duration '{}': {}", duration, e.toString()); //$NON-NLS-1$
            }
        }

        String type = item.getType();

        // the legacy Viewer.background and Viewer.foreground: set by the dark themes only
        RGB background = theme != null && theme.isDark() ? theme.background() : null;
        RGB foreground = theme != null && theme.isDark() ? theme.foreground() : null;
        RGB color2 = CELL_HEAD;
        RGB color3 = CELL_BODY;
        if (background != null) {
            color3 = mix(background, GRAY, 0.9);
            color2 = mix(background, GRAY, 0.7);
        }
        String borderColor = "black"; //$NON-NLS-1$
        if (foreground != null && background != null) {
            borderColor = ViewerTheme.hex(mix(background, foreground, 0.5));
        }

        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE html>\n"); //$NON-NLS-1$
        sb.append("<html>\n"); //$NON-NLS-1$
        sb.append("<head>\n"); //$NON-NLS-1$
        sb.append("<meta http-equiv=\"Content-Type\" content=\"text/html; charset=utf-8\" />\n"); //$NON-NLS-1$
        sb.append(
                "<style>table {border-collapse: collapse; font-size:10pt; font-family: arial, verdana, sans-serif; width:100%; align:center; } "); //$NON-NLS-1$
        sb.append("table.t {margin-bottom:20px;} td { padding: 2px; } "); //$NON-NLS-1$
        sb.append("td.s1 {background-color:").append(ViewerTheme.hex(color2)).append("; "); //$NON-NLS-1$ //$NON-NLS-2$
        sb.append("border: 1px solid ").append(borderColor).append("; text-align:left;} "); //$NON-NLS-1$ //$NON-NLS-2$
        sb.append("td.s2 {background-color:").append(ViewerTheme.hex(color3)).append("; "); //$NON-NLS-1$ //$NON-NLS-2$
        sb.append("border: 1px solid ").append(borderColor).append("; text-align:left;}\n"); //$NON-NLS-1$ //$NON-NLS-2$
        sb.append("textarea {readonly: readonly; height: 60px; width: 100%; resize: none;}\n"); //$NON-NLS-1$
        sb.append("*:focus {outline: none;}\n"); //$NON-NLS-1$
        sb.append("a.play {\n"); //$NON-NLS-1$
        sb.append("  display: inline-block;\n"); //$NON-NLS-1$
        sb.append("  vertical-align: top;\n"); //$NON-NLS-1$
        sb.append("  cursor: pointer;\n"); //$NON-NLS-1$
        sb.append("  width: 26px;\n"); //$NON-NLS-1$
        sb.append("  height: 26px;\n"); //$NON-NLS-1$
        sb.append("  margin: 3px;\n"); //$NON-NLS-1$
        sb.append("  background-image: url(\"data:image/png;base64,").append(playIconBase64).append("\");\n"); //$NON-NLS-1$ //$NON-NLS-2$
        sb.append("  background-position: 0px 0px;\n"); //$NON-NLS-1$
        sb.append("  background-size: 26px 52px;\n"); //$NON-NLS-1$
        sb.append("}\n"); //$NON-NLS-1$
        sb.append("a.play:hover {\n"); //$NON-NLS-1$
        sb.append("  background-position: 0px -26px;\n"); //$NON-NLS-1$
        sb.append("}\n"); //$NON-NLS-1$
        sb.append("</style></head>\n"); //$NON-NLS-1$
        sb.append("<body style=\""); //$NON-NLS-1$

        if (background != null) {
            sb.append("background-color:").append(ViewerTheme.hex(background)).append(";"); //$NON-NLS-1$ //$NON-NLS-2$
        }
        if (foreground != null) {
            sb.append("color:").append(ViewerTheme.hex(foreground)).append(";"); //$NON-NLS-1$ //$NON-NLS-2$
        }
        sb.append("\">\n"); //$NON-NLS-1$

        sb.append("<table class=\"t\">"); //$NON-NLS-1$
        sb.append("<tr>"); //$NON-NLS-1$

        sb.append("<td class=\"s1\" width=\"26px\">"); //$NON-NLS-1$
        sb.append("<a class=\"play\" onclick=\"app.open('"); //$NON-NLS-1$
        if (item.getHash() != null) {
            sb.append(BasicProps.HASH).append(':').append(item.getHash());
        }
        sb.append("')\"/>"); //$NON-NLS-1$
        sb.append("</td>"); //$NON-NLS-1$

        sb.append("<td class=\"s1\">"); //$NON-NLS-1$
        sb.append("<b>").append(SimpleHTMLEncoder.htmlEncode(Messages.getString(VIEWER_BUNDLE, //$NON-NLS-1$
                "AudioViewer.TranscriptionTitle"))).append("</b>"); //$NON-NLS-1$ //$NON-NLS-2$
        if (strConfidence != null) {
            sb.append(" [").append(strConfidence).append("]"); //$NON-NLS-1$ //$NON-NLS-2$
        }
        if (strDuration != null || type != null) {
            sb.append("<br>"); //$NON-NLS-1$
            if (strDuration != null) {
                sb.append(strDuration).append(' ');
            }
            if (type != null) {
                sb.append('(').append(type).append(')');
            }
        }
        sb.append("</td></tr>"); //$NON-NLS-1$

        sb.append("<tr>"); //$NON-NLS-1$
        sb.append("<td colspan=\"2\" class=\"s2\">"); //$NON-NLS-1$
        if (transcription == null) {
            sb.append("<font color=\"gray\"> ["); //$NON-NLS-1$
            sb.append(SimpleHTMLEncoder.htmlEncode(Messages.getString(VIEWER_BUNDLE, "AudioViewer.NoTranscription"))); //$NON-NLS-1$
            sb.append("] </font>"); //$NON-NLS-1$
        } else {
            sb.append(SimpleHTMLEncoder.htmlEncode(transcription));
        }
        sb.append("</td></tr>"); //$NON-NLS-1$

        sb.append("</table>"); //$NON-NLS-1$
        sb.append("</body>"); //$NON-NLS-1$
        sb.append("</html>"); //$NON-NLS-1$

        return sb.toString();
    }

    /**
     * {@code c1} and {@code c2} mixed, {@code weight} of {@code c1} (legacy
     * {@code UiUtil.mix}: {@code c2} below 0, {@code c1} above 1, each
     * component rounded).
     */
    static RGB mix(RGB c1, RGB c2, double weight) {
        if (weight < 0) {
            return c2;
        }
        if (weight > 1) {
            return c1;
        }
        int r = (int) Math.round(c1.red * weight + c2.red * (1 - weight));
        int g = (int) Math.round(c1.green * weight + c2.green * (1 - weight));
        int b = (int) Math.round(c1.blue * weight + c2.blue * (1 - weight));
        return new RGB(r, g, b);
    }

    /**
     * The legacy play icon in base 64, read once from the wrapper (the anchor
     * of the lookup is {@code iped.engine.Version}, a class without toolkit:
     * naming a legacy viewer class would load Swing), or an empty text when
     * the art is missing (the legacy left it empty on a failure too).
     */
    public static String playIconBase64() {
        String icon = playIcon;
        if (icon == null) {
            icon = ""; //$NON-NLS-1$
            try (InputStream in = Version.class.getResourceAsStream(PLAY_ICON)) {
                if (in != null) {
                    icon = Base64.getEncoder().encodeToString(in.readAllBytes());
                } else {
                    LOGGER.warn("The play icon of the audio viewer is missing: {}", PLAY_ICON); //$NON-NLS-1$
                }
            } catch (IOException e) {
                LOGGER.warn("The play icon of the audio viewer is unreadable: {}", PLAY_ICON, e); //$NON-NLS-1$
            }
            playIcon = icon;
        }
        return icon;
    }
}
