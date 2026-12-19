package iped.rcp.viewers.office.uno;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.sun.star.awt.XSystemChildFactory;
import com.sun.star.awt.XWindow;
import com.sun.star.awt.XWindowPeer;
import com.sun.star.beans.NamedValue;
import com.sun.star.bridge.XBridge;
import com.sun.star.bridge.XBridgeFactory;
import com.sun.star.comp.helper.Bootstrap;
import com.sun.star.connection.NoConnectException;
import com.sun.star.connection.XConnection;
import com.sun.star.connection.XConnector;
import com.sun.star.frame.XFrame;
import com.sun.star.frame.XFramesSupplier;
import com.sun.star.lang.EventObject;
import com.sun.star.lang.SystemDependent;
import com.sun.star.lang.XComponent;
import com.sun.star.lang.XEventListener;
import com.sun.star.lang.XMultiComponentFactory;
import com.sun.star.uno.Any;
import com.sun.star.uno.Type;
import com.sun.star.uno.UnoRuntime;
import com.sun.star.uno.XComponentContext;

import iped.rcp.viewers.office.OfficeBridge;
import iped.rcp.viewers.office.OfficeFrame;

/**
 * The UNO implementation of {@link OfficeBridge} (task T095; spike S3, research
 * R15.11). Defined by the child-first {@code UnoClassLoader}, never by the
 * bundle class loader: its {@code com.sun.star.*} types resolve in the UNO
 * runtime jar of that loader, whose {@code PipeConnection} loads the native
 * {@code jpipe} from the {@code program} folder of the installation (an entry
 * of {@code unoinfo java}). No AWT, no NOA, no officebean: the window comes
 * from {@code XSystemChildFactory}, as in the {@code LocalOfficeConnection} of
 * NOA ({@code getOfficeFrame(Composite)}), read with {@code javap} and never
 * linked.
 *
 * <p>
 * The connection is made by hand (the Java {@code Connector} and
 * {@code BridgeFactory} services of a local component context) instead of
 * the {@code UnoUrlResolver}, to hold the bridge: its {@code disposing} tells
 * when the office process ends or the pipe breaks.
 */
public final class UnoOfficeBridge implements OfficeBridge {

    private static final Logger LOGGER = LoggerFactory.getLogger(UnoOfficeBridge.class);

    /** The pause between two connection attempts. */
    private static final long RETRY_MILLIS = 100;

    private static final AtomicInteger FRAME_COUNTER = new AtomicInteger();

    private final List<Runnable> disposeListeners = new CopyOnWriteArrayList<>();
    private final AtomicBoolean disposed = new AtomicBoolean();

    private volatile XComponent bridgeComponent;
    private volatile XComponentContext remoteContext;
    private volatile XMultiComponentFactory serviceManager;

    /** Public, without arguments: created by reflection through the child-first loader. */
    public UnoOfficeBridge() {
    }

    @Override
    public void connect(String pipeName, long timeoutMillis, BooleanSupplier processAlive)
            throws IOException, InterruptedException {
        if (bridgeComponent != null) {
            throw new IllegalStateException("already connected"); //$NON-NLS-1$
        }
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        try {
            XComponentContext local = Bootstrap.createInitialComponentContext(null);
            XMultiComponentFactory localManager = local.getServiceManager();
            XConnector connector = UnoRuntime.queryInterface(XConnector.class,
                    localManager.createInstanceWithContext("com.sun.star.connection.Connector", local)); //$NON-NLS-1$
            XBridgeFactory bridges = UnoRuntime.queryInterface(XBridgeFactory.class,
                    localManager.createInstanceWithContext("com.sun.star.bridge.BridgeFactory", local)); //$NON-NLS-1$
            int attempts = 0;
            while (true) {
                attempts++;
                try {
                    XConnection connection = connector.connect("pipe,name=" + pipeName); //$NON-NLS-1$
                    XBridge bridge = bridges.createBridge("", "urp", connection, null); //$NON-NLS-1$ //$NON-NLS-2$
                    XComponentContext context = UnoRuntime.queryInterface(XComponentContext.class,
                            bridge.getInstance("StarOffice.ComponentContext")); //$NON-NLS-1$
                    if (context == null) {
                        throw new IOException("the office gave no component context"); //$NON-NLS-1$
                    }
                    XComponent component = UnoRuntime.queryInterface(XComponent.class, bridge);
                    component.addEventListener(new BridgeListener());
                    remoteContext = context;
                    serviceManager = context.getServiceManager();
                    bridgeComponent = component;
                    LOGGER.debug("Connected to the office pipe after {} attempts", attempts); //$NON-NLS-1$
                    return;
                } catch (NoConnectException e) {
                    if (!processAlive.getAsBoolean()) {
                        throw new IOException("the office process ended before it accepted the connection"); //$NON-NLS-1$
                    }
                    if (System.nanoTime() - deadline > 0) {
                        throw new IOException("the office did not accept the connection in " + timeoutMillis //$NON-NLS-1$
                                + " ms (" + attempts + " attempts)"); //$NON-NLS-1$ //$NON-NLS-2$
                    }
                    Thread.sleep(RETRY_MILLIS);
                }
            }
        } catch (IOException | InterruptedException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("UNO connection failed: " + e, e); //$NON-NLS-1$
        }
    }

    @Override
    public boolean isConnected() {
        return bridgeComponent != null && !disposed.get();
    }

    @Override
    public void addDisposeListener(Runnable listener) {
        disposeListeners.add(listener);
        if (disposed.get()) {
            listener.run();
        }
    }

    @Override
    public OfficeFrame embed(long parentWindow, boolean xEmbed) throws IOException {
        XMultiComponentFactory manager = connectedManager();
        try {
            XComponentContext context = remoteContext;
            XSystemChildFactory children = UnoRuntime.queryInterface(XSystemChildFactory.class,
                    manager.createInstanceWithContext("com.sun.star.awt.Toolkit", context)); //$NON-NLS-1$
            Object parent;
            short systemType;
            if (xEmbed) {
                // the XID of the GtkSocket, embedded by XEmbed (officebean LocalOfficeWindow.getWrappedWindowHandle)
                NamedValue[] values = { new NamedValue("WINDOW", new Any(Type.HYPER, Long.valueOf(parentWindow))), //$NON-NLS-1$
                        new NamedValue("XEMBED", new Any(Type.BOOLEAN, Boolean.TRUE)) }; //$NON-NLS-1$
                parent = new Any(new Type(NamedValue[].class), values);
                systemType = SystemDependent.SYSTEM_XWINDOW;
            } else {
                parent = new Any(Type.HYPER, Long.valueOf(parentWindow));
                systemType = SystemDependent.SYSTEM_WIN32;
            }
            // the office ignores the process id (VCLXToolkit::createSystemChild)
            XWindowPeer peer = children.createSystemChild(parent, new byte[0], systemType);
            if (peer == null) {
                throw new IOException("the office refused the parent window " + parentWindow); //$NON-NLS-1$
            }
            XWindow window = UnoRuntime.queryInterface(XWindow.class, peer);
            XFrame frame = UnoRuntime.queryInterface(XFrame.class,
                    manager.createInstanceWithContext("com.sun.star.frame.Frame", context)); //$NON-NLS-1$
            frame.initialize(window);
            frame.setName("iped-office-" + FRAME_COUNTER.incrementAndGet()); //$NON-NLS-1$
            XFramesSupplier desktop = UnoRuntime.queryInterface(XFramesSupplier.class,
                    manager.createInstanceWithContext("com.sun.star.frame.Desktop", context)); //$NON-NLS-1$
            frame.setCreator(desktop);
            desktop.getFrames().append(frame);
            return new UnoOfficeFrame(frame, window, peer, xEmbed);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("the office frame could not be created: " + e, e); //$NON-NLS-1$
        }
    }

    @Override
    public void dispose() {
        XComponent component = bridgeComponent;
        if (component != null) {
            try {
                component.dispose();
            } catch (RuntimeException e) {
                LOGGER.debug("The UNO bridge failed to dispose: {}", e.toString()); //$NON-NLS-1$
            }
        }
        markDisposed();
    }

    private XMultiComponentFactory connectedManager() throws IOException {
        XMultiComponentFactory manager = serviceManager;
        if (manager == null || disposed.get()) {
            throw new IOException("the UNO bridge is not connected"); //$NON-NLS-1$
        }
        return manager;
    }

    private void markDisposed() {
        if (disposed.compareAndSet(false, true)) {
            for (Runnable listener : disposeListeners) {
                try {
                    listener.run();
                } catch (RuntimeException e) {
                    LOGGER.warn("A listener of the end of the UNO bridge failed", e); //$NON-NLS-1$
                }
            }
        }
    }

    /** The end of the bridge: the office process ended or the pipe broke. */
    private final class BridgeListener implements XEventListener {

        @Override
        public void disposing(EventObject event) {
            LOGGER.debug("The UNO bridge to the office was disposed"); //$NON-NLS-1$
            markDisposed();
        }
    }
}
