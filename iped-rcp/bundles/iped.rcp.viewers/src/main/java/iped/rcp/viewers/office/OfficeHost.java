package iped.rcp.viewers.office;

import java.lang.reflect.Field;

import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Listener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The SWT side of the Office viewer (task T095; spike S3, research R15.11): a
 * {@link Composite} with {@link SWT#EMBEDDED}, whose native window is the parent
 * of the container window of an office frame ({@link OfficeRuntime#embed}).
 *
 * <ul>
 * <li>Windows: the parent is the HWND of the composite ({@code Control.handle});
 * SWT resizes the first child window of another process by itself, in
 * physical pixels and without blocking ({@code SetWindowPos} with
 * {@code SWP_ASYNCWINDOWPOS}, {@code Composite.resizeEmbeddedHandle}), at its
 * creation ({@code WM_PARENTNOTIFY}) and at every {@code WM_SIZE}, and hides
 * and unparents it when the composite is disposed.</li>
 * <li>X11 (GTK): the parent is the XID of the {@code GtkSocket} of the
 * composite ({@code Composite.embeddedHandle}, only in the GTK fragment, read
 * by reflection), embedded by XEmbed; in a native Wayland session SWT creates
 * no socket and the handle is 0: the viewer is then degraded
 * ({@link OfficeEmbedding}, divergence DV-83, step 3/4). To be checked in the
 * Linux phase (task T154).</li>
 * </ul>
 * Everything here runs on the UI thread; the UNO calls run in jobs.
 */
public final class OfficeHost {

    private static final Logger LOGGER = LoggerFactory.getLogger(OfficeHost.class);

    private final Composite control;

    /**
     * Creates the composite. UI thread.
     *
     * @param parent the parent of the composite
     */
    public OfficeHost(Composite parent) {
        this.control = new Composite(parent, SWT.EMBEDDED);
    }

    /** The composite that holds the office window. */
    public Composite control() {
        return control;
    }

    /** Whether the parent window is an X11 socket (GTK) instead of an HWND. */
    public static boolean isXEmbed() {
        return "gtk".equals(SWT.getPlatform()); //$NON-NLS-1$
    }

    /**
     * The native parent handle of the office window, read on the UI thread: the
     * HWND of the composite on Windows, the XID of its socket on X11; 0 when
     * there is none (a native Wayland session) or it cannot be read.
     */
    public long nativeHandle() {
        if (control.isDisposed()) {
            return 0;
        }
        try {
            if (isXEmbed()) {
                Field embedded = Composite.class.getDeclaredField("embeddedHandle"); //$NON-NLS-1$
                embedded.setAccessible(true);
                return embedded.getLong(control);
            }
            Field handle = Control.class.getField("handle"); //$NON-NLS-1$
            return handle.getLong(control);
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOGGER.warn("The native handle of the Office viewer could not be read: {}", e.toString()); //$NON-NLS-1$
            return 0;
        }
    }

    /**
     * Has {@code runtime} closed when {@code display} is disposed, before its
     * shells: the office is stopped before SWT hides and unparents its window
     * ({@code Composite.releaseWidget}), which a hung office could not answer.
     * UI thread.
     *
     * @return the listener, to remove with {@code display.removeListener}
     */
    public static Listener closeWith(Display display, OfficeRuntime runtime) {
        Listener listener = new Listener() {
            @Override
            public void handleEvent(Event event) {
                runtime.close();
            }
        };
        display.addListener(SWT.Dispose, listener);
        return listener;
    }
}
