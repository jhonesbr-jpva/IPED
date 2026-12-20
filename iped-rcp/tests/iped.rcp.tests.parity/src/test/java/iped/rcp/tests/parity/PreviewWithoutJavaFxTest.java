package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.tests.parity.RcpToolkitFreeBytecodeTest.ClassRefs;
import iped.rcp.tests.parity.RcpToolkitFreeBytecodeTest.ScannedClass;

/**
 * Tasks T133, T135, T136 and T143 (step L2a of task T154; FR-031): the preview
 * part builds no JavaFX component and no legacy viewer at all. The legacy HTML
 * and e-mail viewers that the legacy fallback of the preview built until task
 * T136 made a {@code JFXPanel} in their constructors ({@code EmailViewer}
 * extends {@code HtmlLinkViewer}, an {@code HtmlViewer}), which started
 * JavaFX as soon as the preview was created, whatever the item shown — on GTK
 * a second GTK loop that hangs the UI thread (research R7). Since task T143
 * the fallback ({@code LegacyPreviewFallbackViewer}, the legacy
 * {@code MultiViewer} in an SWT_AWT bridge) and the rest of the bridge are
 * deleted, and the toolkit guard of task T121 has no {@code migration:T143}
 * entry left:
 * <ul>
 * <li>the preview part and the SWT viewers it registers (HTML, e-mail, MSG,
 * image, TIFF, PDF and, since task T095, Office, CAD and referenced file)
 * name no JavaFX type and none of the legacy viewers that use JavaFX
 * ({@code HtmlViewer}, {@code HtmlLinkViewer}, {@code EmailViewer},
 * {@code MsgViewer}, {@code AudioViewer}, {@code MetadataViewer}: the classes
 * of iped-viewers that import {@code javafx});</li>
 * <li>the preview part registers only SWT viewers and names neither a legacy
 * viewer nor the bridge;</li>
 * <li>no class of the bridge is left among the scanned production classes,
 * and none of them names one (task T143; the product leg, which lists the
 * bundles of the materialized product, is {@code RcpBridgeFreeProductTest}).</li>
 * </ul>
 * The run-time leg (no {@code JavaFX Application Thread} after the preview
 * shows an HTML page, an e-mail and an Outlook message) is the SWTBot
 * {@code MailViewerTest}; the GTK leg is the Linux phase (task T154).
 */
class PreviewWithoutJavaFxTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(PreviewWithoutJavaFxTest.class);

    /** The legacy viewers that build JavaFX components (the iped-viewers classes that import javafx). */
    static final Set<String> JAVAFX_VIEWERS = Set.of("iped/viewers/HtmlViewer", "iped/viewers/HtmlLinkViewer", //$NON-NLS-1$ //$NON-NLS-2$
            "iped/viewers/EmailViewer", "iped/viewers/MsgViewer", "iped/viewers/AudioViewer", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            "iped/viewers/MetadataViewer"); //$NON-NLS-1$

    /** The classes of the preview: the part and the SWT viewers it registers. */
    private static final List<String> PREVIEW_PREFIXES = List.of("iped/rcp/viewers/part/PreviewViewerPart", //$NON-NLS-1$
            "iped/rcp/viewers/html/", "iped/rcp/viewers/mail/", "iped/rcp/viewers/image/", "iped/rcp/viewers/web/", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            "iped/rcp/viewers/pdf/", "iped/rcp/viewers/office/", "iped/rcp/viewers/cad/", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            "iped/rcp/viewers/reference/", "iped/rcp/viewers/SwtMultiViewer"); //$NON-NLS-1$ //$NON-NLS-2$

    /** The part of the preview. */
    private static final String PREVIEW_PART = "iped/rcp/viewers/part/PreviewViewerPart"; //$NON-NLS-1$

    @Test
    void theBridgeAndTheLegacyFallbackOfThePreviewAreGoneSinceT143() throws IOException {
        List<ScannedClass> classes = RcpToolkitFreeBytecodeTest.rcpClasses();
        assertFalse(classes.isEmpty(), "the production classes of the RCP are scanned");
        List<String> left = new ArrayList<>();
        List<String> naming = new ArrayList<>();
        for (ScannedClass scanned : classes) {
            String name = scanned.refs().name();
            if (RcpBridgeFreeProductTest.isBridgeClass(name)) {
                left.add(name);
            }
            for (String type : types(scanned.refs())) {
                if (RcpBridgeFreeProductTest.isBridgeClass(type)) {
                    naming.add(name + " -> " + type);
                }
            }
            for (String constant : scanned.refs().strings()) {
                if (RcpBridgeFreeProductTest.isBridgeClass(constant.replace('.', '/'))) {
                    naming.add(name + " -> \"" + constant + '"');
                }
            }
        }
        assertTrue(left.isEmpty(), "classes of the bridge deleted in T143 are still built: " + left);
        assertTrue(naming.isEmpty(), "production classes name the bridge deleted in T143: " + naming);
        LOGGER.info("T143: none of the {} scanned production classes is or names a class of the bridge", //$NON-NLS-1$
                classes.size());
    }

    @Test
    void thePreviewAndItsSwtViewersNameNoJavaFxViewer() throws IOException {
        List<ScannedClass> preview = classesOf(PREVIEW_PREFIXES);
        assertTrue(preview.stream().anyMatch(c -> c.refs().name().equals("iped/rcp/viewers/mail/EmailContentViewer")), //$NON-NLS-1$
                "the e-mail viewer of T135 is scanned");
        assertTrue(preview.stream().anyMatch(c -> c.refs().name().equals("iped/rcp/viewers/mail/MsgContentViewer")), //$NON-NLS-1$
                "the MSG viewer of T135 is scanned");
        assertTrue(preview.stream().anyMatch(c -> c.refs().name().equals("iped/rcp/viewers/pdf/PdfJsContentViewer")), //$NON-NLS-1$
                "the PDF viewer of T136 is scanned");
        for (ScannedClass scanned : preview) {
            for (String type : types(scanned.refs())) {
                assertNoJavaFx(scanned.refs().name(), type);
                assertFalse(type.equals("iped/viewers/IcePDFViewer") || type.startsWith("org/icepdf/"), //$NON-NLS-1$ //$NON-NLS-2$
                        scanned.refs().name() + " names the legacy PDF viewer " + type);
            }
        }
    }

    @Test
    void thePreviewRegistersNoLegacyViewerSinceT136() throws IOException {
        List<ScannedClass> part = classesOf(List.of(PREVIEW_PART));
        assertFalse(part.isEmpty(), "the preview part is scanned");
        for (ScannedClass scanned : part) {
            Set<String> types = types(scanned.refs());
            assertFalse(types.stream().anyMatch(RcpBridgeFreeProductTest::isBridgeClass),
                    scanned.refs().name() + " names the SWT_AWT bridge deleted in T143: " + types);
            assertFalse(types.stream().anyMatch(t -> t.startsWith("iped/viewers/")), //$NON-NLS-1$
                    scanned.refs().name() + " names a legacy viewer: " + types);
        }
        // the part itself, not one of its nested classes (the listener of the Office lookup, T095)
        ScannedClass top = part.stream().filter(c -> c.refs().name().equals(PREVIEW_PART)).findFirst()
                .orElseThrow(() -> new AssertionError("the preview part itself is not scanned"));
        Set<String> registered = types(top.refs());
        assertTrue(registered.contains("iped/rcp/viewers/pdf/PdfJsContentViewer"), //$NON-NLS-1$
                "the preview registers the PDF viewer of T136");
        assertTrue(registered.contains("iped/rcp/viewers/cad/CadContentViewer") //$NON-NLS-1$
                && registered.contains("iped/rcp/viewers/reference/ReferencedContentViewer"), //$NON-NLS-1$
                "the preview registers the CAD and referenced file viewers of T095");
    }

    private static void assertNoJavaFx(String owner, String type) {
        assertFalse(type.startsWith("javafx/") || type.startsWith("com/sun/javafx/"), //$NON-NLS-1$ //$NON-NLS-2$
                owner + " names the JavaFX type " + type);
        assertFalse(JAVAFX_VIEWERS.contains(type) || JAVAFX_VIEWERS.stream().anyMatch(v -> type.startsWith(v + '$')),
                owner + " names the legacy JavaFX viewer " + type);
    }

    /** The scanned production classes whose names start with one of {@code prefixes} (nested classes included). */
    private static List<ScannedClass> classesOf(List<String> prefixes) throws IOException {
        List<ScannedClass> found = new ArrayList<>();
        for (ScannedClass scanned : RcpToolkitFreeBytecodeTest.rcpClasses()) {
            String name = scanned.refs().name();
            for (String prefix : prefixes) {
                if (prefix.endsWith("/") ? name.startsWith(prefix) //$NON-NLS-1$
                        : name.equals(prefix) || name.startsWith(prefix + '$')) {
                    found.add(scanned);
                    break;
                }
            }
        }
        return found;
    }

    /** The class types a class names: its constant pool and its descriptors. */
    private static Set<String> types(ClassRefs refs) {
        Set<String> types = new TreeSet<>(refs.classes());
        types.addAll(refs.descriptorTypes());
        return types;
    }
}
