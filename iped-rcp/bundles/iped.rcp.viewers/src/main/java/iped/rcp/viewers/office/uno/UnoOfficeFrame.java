package iped.rcp.viewers.office.uno;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.sun.star.awt.Rectangle;
import com.sun.star.awt.SystemDependentXWindow;
import com.sun.star.awt.XBitmap;
import com.sun.star.awt.XDevice;
import com.sun.star.awt.XSystemDependentWindowPeer;
import com.sun.star.awt.XWindow;
import com.sun.star.awt.XWindowPeer;
import com.sun.star.beans.PropertyValue;
import com.sun.star.beans.XPropertySet;
import com.sun.star.document.MacroExecMode;
import com.sun.star.document.UpdateDocMode;
import com.sun.star.frame.XComponentLoader;
import com.sun.star.frame.XController;
import com.sun.star.frame.XFrame;
import com.sun.star.frame.XLayoutManager;
import com.sun.star.frame.XModel;
import com.sun.star.frame.XStorable;
import com.sun.star.lang.SystemDependent;
import com.sun.star.lang.XComponent;
import com.sun.star.lang.XServiceInfo;
import com.sun.star.presentation.XPresentation;
import com.sun.star.presentation.XPresentation2;
import com.sun.star.presentation.XPresentationSupplier;
import com.sun.star.ui.XUIElement;
import com.sun.star.uno.AnyConverter;
import com.sun.star.uno.UnoRuntime;
import com.sun.star.util.XCloseable;
import com.sun.star.util.XModifiable;
import com.sun.star.view.DocumentZoomType;
import com.sun.star.view.XViewSettingsSupplier;

import iped.rcp.viewers.office.OfficeDocumentState;
import iped.rcp.viewers.office.OfficeDocumentState.Kind;
import iped.rcp.viewers.office.OfficeFrame;
import iped.rcp.viewers.office.OfficeHit;
import iped.rcp.viewers.office.OfficeLayoutState;
import iped.rcp.viewers.office.OfficeView;

/**
 * An office frame embedded in a native window of the UI (task T095), the
 * {@link OfficeFrame} of {@link UnoOfficeBridge}. Defined by the child-first
 * {@code UnoClassLoader}, as the bridge.
 *
 * <p>
 * The load descriptor hardens the one of the legacy viewer: NOA's
 * {@code DocumentDescriptor.DEFAULT}, which the legacy viewer used with
 * {@code setReadOnly(true)} ({@code LibreOfficeViewer.java:349-351}), set
 * {@code MacroExecutionMode} 8 ({@code FROM_LIST_AND_SIGNED_NO_WARN}: macros
 * of trusted locations and signed ones ran without a warning) and no
 * {@code UpdateDocMode} (the links followed the configuration of the profile);
 * read with {@code javap} in {@code noa-libre-3.0-20190212.jar} (spike S3,
 * research R15.11). Here macros never run ({@code NEVER_EXECUTE}) and links
 * are never updated ({@code NO_UPDATE}). The copy of a spreadsheet of less than
 * 20 MB is loaded writable, as the legacy viewer loaded it, so Calc takes the
 * highlight (step 3/4).
 *
 * <p>
 * The highlight of the query terms and the navigation of its hits are in
 * {@link UnoOfficeHits} (step 3/4); the hits belong to the document shown and
 * are forgotten when another one is loaded. Before another document replaces
 * the one shown, the latter is marked unmodified, so the frame never asks to
 * save it.
 */
final class UnoOfficeFrame implements OfficeFrame {

    private static final Logger LOGGER = LoggerFactory.getLogger(UnoOfficeFrame.class);

    /** The URL of a new, empty Writer document. */
    static final String BLANK_URL = "private:factory/swriter"; //$NON-NLS-1$

    private static final String SELF = "_self"; //$NON-NLS-1$

    /**
     * The bars the legacy viewer hid after every load: NOA
     * {@code ILayoutManager.ALL_BARS_URLS} (read with {@code javap} in
     * {@code noa-libre-3.0-20190212.jar}), in its order.
     */
    static final List<String> ALL_BARS = List.of("private:resource/menubar/menubar", //$NON-NLS-1$
            "private:resource/statusbar/statusbar", "private:resource/toolbar/toolbar", //$NON-NLS-1$ //$NON-NLS-2$
            "private:resource/toolbar/alignmentbar", "private:resource/toolbar/arrowshapes", //$NON-NLS-1$ //$NON-NLS-2$
            "private:resource/toolbar/basicshapes", "private:resource/toolbar/calloutshapes", //$NON-NLS-1$ //$NON-NLS-2$
            "private:resource/toolbar/drawbar", "private:resource/toolbar/drawobjectbar", //$NON-NLS-1$ //$NON-NLS-2$
            "private:resource/toolbar/extrusionobjectbar", "private:resource/toolbar/fontworkobjectbar", //$NON-NLS-1$ //$NON-NLS-2$
            "private:resource/toolbar/fontworkshapetypes", "private:resource/toolbar/formatobjectbar", //$NON-NLS-1$ //$NON-NLS-2$
            "private:resource/toolbar/formcontrols", "private:resource/toolbar/formdesign", //$NON-NLS-1$ //$NON-NLS-2$
            "private:resource/toolbar/formsfilterbar", "private:resource/toolbar/formsnavigationbar", //$NON-NLS-1$ //$NON-NLS-2$
            "private:resource/toolbar/formsobjectbar", "private:resource/toolbar/formtextobjectbar", //$NON-NLS-1$ //$NON-NLS-2$
            "private:resource/toolbar/fullscreenbar", "private:resource/toolbar/graphicobjectbar", //$NON-NLS-1$ //$NON-NLS-2$
            "private:resource/toolbar/insertbar", "private:resource/toolbar/insertcellsbar", //$NON-NLS-1$ //$NON-NLS-2$
            "private:resource/toolbar/insertobjectbar", "private:resource/toolbar/mediaobjectbar", //$NON-NLS-1$ //$NON-NLS-2$
            "private:resource/toolbar/moreformcontrols", "private:resource/toolbar/previewbar", //$NON-NLS-1$ //$NON-NLS-2$
            "private:resource/toolbar/standardbar", "private:resource/toolbar/starshapes", //$NON-NLS-1$ //$NON-NLS-2$
            "private:resource/toolbar/symbolshapes", "private:resource/toolbar/textobjectbar", //$NON-NLS-1$ //$NON-NLS-2$
            "private:resource/toolbar/viewerbar"); //$NON-NLS-1$

    private final XFrame frame;
    private final XWindow window;
    private final XWindowPeer peer;
    private final boolean xEmbed;
    private final AtomicBoolean disposed = new AtomicBoolean();
    private final UnoOfficeHits hits;

    UnoOfficeFrame(XFrame frame, XWindow window, XWindowPeer peer, boolean xEmbed) {
        this.frame = frame;
        this.window = window;
        this.peer = peer;
        this.xEmbed = xEmbed;
        this.hits = new UnoOfficeHits(frame);
    }

    @Override
    public OfficeDocumentState load(URI file, String filterName, String filterOptions, boolean writable)
            throws IOException {
        List<PropertyValue> properties = new ArrayList<>(List.of(property("ReadOnly", Boolean.valueOf(!writable)), //$NON-NLS-1$
                property("MacroExecutionMode", Short.valueOf(MacroExecMode.NEVER_EXECUTE)), //$NON-NLS-1$
                property("UpdateDocMode", Short.valueOf(UpdateDocMode.NO_UPDATE)), //$NON-NLS-1$
                property("AsTemplate", Boolean.FALSE), //$NON-NLS-1$
                property("Hidden", Boolean.FALSE))); //$NON-NLS-1$
        if (filterName != null) {
            properties.add(property("FilterName", filterName)); //$NON-NLS-1$
        }
        if (filterOptions != null) {
            properties.add(property("FilterOptions", filterOptions)); //$NON-NLS-1$
        }
        PropertyValue[] descriptor = properties.toArray(PropertyValue[]::new);
        OfficeDocumentState state = load(file.toASCIIString(), descriptor);
        window.setVisible(true);
        return state;
    }

    @Override
    public OfficeDocumentState loadBlank() throws IOException {
        window.setVisible(false);
        return load(BLANK_URL, new PropertyValue[] { property("Hidden", Boolean.TRUE) }); //$NON-NLS-1$
    }

    private OfficeDocumentState load(String url, PropertyValue[] descriptor) throws IOException {
        checkNotDisposed();
        hits.clear();
        // a writable copy changed by the highlight (or by the user) would ask to be saved
        // when the frame replaces it
        UnoOfficeHits.unmodified(currentModel());
        try {
            XComponentLoader loader = UnoRuntime.queryInterface(XComponentLoader.class, frame);
            XComponent component = loader.loadComponentFromURL(url, SELF, 0, descriptor);
            if (component == null) {
                throw new IOException("the office loaded nothing from " + url); //$NON-NLS-1$
            }
            return stateOf(UnoRuntime.queryInterface(XModel.class, component));
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("the office failed to load " + url + ": " + e, e); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    @Override
    public OfficeDocumentState state() {
        if (disposed.get()) {
            return null;
        }
        try {
            XController controller = frame.getController();
            return controller == null ? null : stateOf(controller.getModel());
        } catch (RuntimeException e) {
            LOGGER.debug("The state of the office document could not be read: {}", e.toString()); //$NON-NLS-1$
            return null;
        }
    }

    @Override
    public int highlight(List<String> terms, BooleanSupplier cancelled) {
        if (disposed.get()) {
            return 0;
        }
        XModel model = currentModel();
        Kind kind = kindOrNull(model);
        return kind == null ? 0 : hits.highlight(model, kind, terms, cancelled);
    }

    @Override
    public boolean showHit(int index) {
        return !disposed.get() && hits.show(index);
    }

    @Override
    public OfficeView view() {
        XModel model = disposed.get() ? null : currentModel();
        Kind kind = kindOrNull(model);
        return hits.view(kind == null ? null : model, kind == null ? Kind.OTHER : kind);
    }

    /** The kind of {@code model}, {@code null} without a model or when the office does not answer. */
    private static Kind kindOrNull(XModel model) {
        if (model == null) {
            return null;
        }
        try {
            return kindOf(model);
        } catch (RuntimeException e) {
            LOGGER.debug("The kind of the office document could not be read: {}", e.toString()); //$NON-NLS-1$
            return null;
        }
    }

    @Override
    public List<OfficeHit> describeHits() {
        return disposed.get() ? List.of() : hits.describe();
    }

    /** The model of the document of the frame, or {@code null}. */
    private XModel currentModel() {
        try {
            XController controller = frame.getController();
            return controller == null ? null : controller.getModel();
        } catch (RuntimeException e) {
            LOGGER.debug("The model of the office frame could not be read: {}", e.toString()); //$NON-NLS-1$
            return null;
        }
    }

    @Override
    public OfficeLayoutState adjustLayout() {
        if (disposed.get()) {
            return new OfficeLayoutState(List.of(), -1);
        }
        XLayoutManager layout = null;
        try {
            XPropertySet frameProperties = UnoRuntime.queryInterface(XPropertySet.class, frame);
            layout = frameProperties == null ? null
                    : UnoRuntime.queryInterface(XLayoutManager.class, frameProperties.getPropertyValue("LayoutManager")); //$NON-NLS-1$
            if (layout != null) {
                for (String bar : ALL_BARS) {
                    hideBar(layout, bar);
                }
            }
        } catch (Exception e) {
            // the legacy viewer ignored a failure of the layout as well
            LOGGER.debug("The bars of the office frame could not be hidden: {}", e.toString()); //$NON-NLS-1$
        }
        int zoomType = -1;
        try {
            XController controller = frame.getController();
            XModel model = controller == null ? null : controller.getModel();
            if (model != null && kindOf(model) == Kind.TEXT) {
                XViewSettingsSupplier views = UnoRuntime.queryInterface(XViewSettingsSupplier.class, controller);
                if (views != null) {
                    XPropertySet settings = views.getViewSettings();
                    // NOA ITextDocument.zoom(PAGE_WIDTH, 100): the value is only set for BY_VALUE
                    settings.setPropertyValue("ZoomType", Short.valueOf(DocumentZoomType.PAGE_WIDTH)); //$NON-NLS-1$
                    zoomType = number(settings.getPropertyValue("ZoomType")); //$NON-NLS-1$
                }
            }
        } catch (Exception e) {
            LOGGER.debug("The office text document could not be zoomed to the page width: {}", e.toString()); //$NON-NLS-1$
        }
        List<String> visible = new ArrayList<>();
        if (layout != null) {
            for (String bar : ALL_BARS) {
                try {
                    if (layout.isElementVisible(bar)) {
                        visible.add(bar);
                    }
                } catch (RuntimeException e) {
                    LOGGER.debug("The bar {} of the office frame could not be read: {}", bar, e.toString()); //$NON-NLS-1$
                }
            }
        }
        return new OfficeLayoutState(visible, zoomType);
    }

    /**
     * Hides one bar as NOA {@code LayoutManager.hideElement(url, true)}: the
     * element, when the frame has it, is made persistent and hidden.
     */
    private static void hideBar(XLayoutManager layout, String bar) {
        try {
            XUIElement element = layout.getElement(bar);
            if (element != null) {
                XPropertySet properties = UnoRuntime.queryInterface(XPropertySet.class, element);
                if (properties != null) {
                    properties.setPropertyValue("Persistent", Boolean.TRUE); //$NON-NLS-1$
                }
                layout.hideElement(bar);
            }
        } catch (Exception e) {
            LOGGER.debug("The bar {} of the office frame could not be hidden: {}", bar, e.toString()); //$NON-NLS-1$
        }
    }

    @Override
    public boolean isSlideShowRunning() {
        if (disposed.get()) {
            return false;
        }
        try {
            XController controller = frame.getController();
            XModel model = controller == null ? null : controller.getModel();
            XPresentationSupplier supplier = UnoRuntime.queryInterface(XPresentationSupplier.class, model);
            XPresentation presentation = supplier == null ? null : supplier.getPresentation();
            XPresentation2 running = UnoRuntime.queryInterface(XPresentation2.class, presentation);
            return running != null && running.isRunning();
        } catch (RuntimeException e) {
            LOGGER.debug("The slide show of the office document could not be read: {}", e.toString()); //$NON-NLS-1$
            return false;
        }
    }

    @Override
    public byte[] snapshot() {
        if (disposed.get()) {
            return null;
        }
        try {
            Rectangle size = window.getPosSize();
            XDevice device = UnoRuntime.queryInterface(XDevice.class, window);
            if (device == null || size.Width <= 0 || size.Height <= 0) {
                return null;
            }
            // the legacy copyScreen also drew the bitmap back on the window through a display
            // bitmap (XGraphics.draw), which changes nothing in the image: left out
            XBitmap bitmap = device.createBitmap(0, 0, size.Width, size.Height);
            return bitmap == null ? null : bitmap.getDIB();
        } catch (RuntimeException e) {
            LOGGER.debug("No image of the office frame: {}", e.toString()); //$NON-NLS-1$
            return null;
        }
    }

    @Override
    public void setVisible(boolean visible) {
        if (!disposed.get()) {
            window.setVisible(visible);
        }
    }

    @Override
    public long windowHandle() {
        try {
            XSystemDependentWindowPeer system = UnoRuntime.queryInterface(XSystemDependentWindowPeer.class, peer);
            if (system == null) {
                return 0;
            }
            if (xEmbed) {
                Object handle = system.getWindowHandle(new byte[0], SystemDependent.SYSTEM_XWINDOW);
                return handle instanceof SystemDependentXWindow xWindow ? xWindow.WindowHandle : 0;
            }
            Object handle = system.getWindowHandle(new byte[0], SystemDependent.SYSTEM_WIN32);
            return AnyConverter.isVoid(handle) ? 0 : AnyConverter.toLong(handle);
        } catch (RuntimeException e) {
            LOGGER.debug("The window handle of the office frame could not be read: {}", e.toString()); //$NON-NLS-1$
            return 0;
        }
    }

    @Override
    public void dispose() {
        if (!disposed.compareAndSet(false, true)) {
            return;
        }
        hits.clear();
        // as before a load: the closing frame suspends its controller, which asks to save a
        // modified document (a writable copy the user changed) and would wait for the answer
        UnoOfficeHits.unmodified(currentModel());
        try {
            XCloseable closeable = UnoRuntime.queryInterface(XCloseable.class, frame);
            if (closeable != null) {
                closeable.close(true);
            } else {
                frame.dispose();
            }
        } catch (Exception e) {
            LOGGER.debug("The office frame failed to close: {}", e.toString()); //$NON-NLS-1$
            try {
                frame.dispose();
            } catch (RuntimeException e2) {
                LOGGER.debug("The office frame failed to dispose: {}", e2.toString()); //$NON-NLS-1$
            }
        }
    }

    private void checkNotDisposed() throws IOException {
        if (disposed.get()) {
            throw new IOException("the office frame was disposed"); //$NON-NLS-1$
        }
    }

    /** The state of {@code model}, read over UNO; {@code null} for no model. */
    static OfficeDocumentState stateOf(XModel model) {
        if (model == null) {
            return null;
        }
        int macroMode = -1;
        int updateMode = -1;
        boolean hidden = false;
        for (PropertyValue argument : model.getArgs()) {
            switch (argument.Name) {
                case "MacroExecutionMode": //$NON-NLS-1$
                    macroMode = number(argument.Value);
                    break;
                case "UpdateDocMode": //$NON-NLS-1$
                    updateMode = number(argument.Value);
                    break;
                case "Hidden": //$NON-NLS-1$
                    hidden = Boolean.TRUE.equals(argument.Value);
                    break;
                default:
                    break;
            }
        }
        XStorable storable = UnoRuntime.queryInterface(XStorable.class, model);
        XModifiable modifiable = UnoRuntime.queryInterface(XModifiable.class, model);
        String url = model.getURL();
        return new OfficeDocumentState(url == null ? "" : url, kindOf(model), //$NON-NLS-1$
                storable != null && storable.isReadonly(), macroMode, updateMode, hidden,
                modifiable != null && modifiable.isModified());
    }

    private static Kind kindOf(XModel model) {
        XServiceInfo info = UnoRuntime.queryInterface(XServiceInfo.class, model);
        if (info == null) {
            return Kind.OTHER;
        }
        if (info.supportsService("com.sun.star.text.TextDocument")) { //$NON-NLS-1$
            return Kind.TEXT;
        }
        if (info.supportsService("com.sun.star.sheet.SpreadsheetDocument")) { //$NON-NLS-1$
            return Kind.SPREADSHEET;
        }
        if (info.supportsService("com.sun.star.presentation.PresentationDocument")) { //$NON-NLS-1$
            return Kind.PRESENTATION;
        }
        if (info.supportsService("com.sun.star.drawing.DrawingDocument")) { //$NON-NLS-1$
            return Kind.DRAWING;
        }
        return Kind.OTHER;
    }

    private static int number(Object value) {
        return value instanceof Number n ? n.intValue() : -1;
    }

    private static PropertyValue property(String name, Object value) {
        PropertyValue property = new PropertyValue();
        property.Name = name;
        property.Value = value;
        return property;
    }
}
