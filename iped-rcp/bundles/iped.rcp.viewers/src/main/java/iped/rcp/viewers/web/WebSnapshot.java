package iped.rcp.viewers.web;

import java.lang.reflect.Method;

import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTError;
import org.eclipse.swt.SWTException;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The image of a web page as the screen shows it, for "copy viewer image" of
 * the web viewers (inventory VW-25; the legacy {@code copyScreen()} painted
 * the panel of the JavaFX {@code WebView}).
 *
 * <p>
 * On Windows the WebView2 of the {@code Browser} draws through DirectComposition
 * in a window of the runtime: {@code Control.print} (a {@code PrintWindow}
 * without flags, {@code Control.java:2306} of SWT 3.126) gives a white area
 * there (spike S1, research R15.11), and only {@code PrintWindow} with
 * {@code PW_RENDERFULLCONTENT} renders the page. SWT keeps that call in its
 * internal {@code OS} class, reached here by reflection: the window of the
 * shell is captured and the area of the browser is cut out of it. Elsewhere
 * (WebKitGTK) {@code Control.print} of the browser, to be confirmed in the
 * Linux legs (task T154). Any failure gives {@code null}: nothing is copied.
 *
 * <p>
 * UI thread.
 */
public final class WebSnapshot {

    private static final Logger LOGGER = LoggerFactory.getLogger(WebSnapshot.class);

    /** {@code PrintWindow} flag that renders the DirectComposition content of the window (Windows 8.1+). */
    static final int PW_RENDERFULLCONTENT = 2;

    private WebSnapshot() {
    }

    /** The image of {@code control} (a {@code Browser}) as shown, at 100% scale, or {@code null}. UI thread. */
    public static ImageData of(Control control) {
        if (control == null || control.isDisposed() || !control.isVisible()) {
            return null;
        }
        Point size = control.getSize();
        if (size.x <= 0 || size.y <= 0) {
            return null;
        }
        try {
            return "win32".equals(SWT.getPlatform()) ? printWindow(control) : printControl(control, size); //$NON-NLS-1$
        } catch (ReflectiveOperationException | SWTException | SWTError | RuntimeException e) {
            LOGGER.debug("The web page could not be captured: {}", e.toString()); //$NON-NLS-1$
            return null;
        }
    }

    /** {@code PrintWindow} with {@code PW_RENDERFULLCONTENT} of the shell, cut to the area of {@code control}. */
    private static ImageData printWindow(Control control) throws ReflectiveOperationException {
        Shell shell = control.getShell();
        Rectangle window = shell.getBounds();
        if (window.width <= 0 || window.height <= 0) {
            return null;
        }
        // an image of the size of the window in points: its handle has the size of the window in pixels at
        // any scale, and its data, at 100%, maps the window bounds onto itself
        Image whole = new Image(shell.getDisplay(), window.width, window.height);
        try {
            GC gc = new GC(whole);
            try {
                long hdc = GC.class.getField("handle").getLong(gc); //$NON-NLS-1$
                long hwnd = Control.class.getField("handle").getLong(shell); //$NON-NLS-1$
                Class<?> os = Class.forName("org.eclipse.swt.internal.win32.OS"); //$NON-NLS-1$
                Method printWindow = os.getMethod("PrintWindow", long.class, long.class, int.class); //$NON-NLS-1$
                Object printed = printWindow.invoke(null, hwnd, hdc, PW_RENDERFULLCONTENT);
                if (Boolean.FALSE.equals(printed)) {
                    return null;
                }
            } finally {
                gc.dispose();
            }
            Point origin = control.toDisplay(0, 0);
            Point size = control.getSize();
            Rectangle area = new Rectangle(origin.x - window.x, origin.y - window.y, size.x, size.y)
                    .intersection(new Rectangle(0, 0, window.width, window.height));
            if (area.width <= 0 || area.height <= 0) {
                return null;
            }
            return cut(whole, area);
        } finally {
            whole.dispose();
        }
    }

    /** {@code Control.print} of {@code control}. */
    private static ImageData printControl(Control control, Point size) {
        Image image = new Image(control.getDisplay(), size.x, size.y);
        try {
            GC gc = new GC(image);
            try {
                if (!control.print(gc)) {
                    return null;
                }
            } finally {
                gc.dispose();
            }
            return image.getImageData();
        } finally {
            image.dispose();
        }
    }

    /** The {@code area} (in points) of {@code image}, as image data at 100%. */
    private static ImageData cut(Image image, Rectangle area) {
        Image part = new Image(image.getDevice(), area.width, area.height);
        try {
            GC gc = new GC(part);
            try {
                gc.drawImage(image, area.x, area.y, area.width, area.height, 0, 0, area.width, area.height);
            } finally {
                gc.dispose();
            }
            return part.getImageData();
        } finally {
            part.dispose();
        }
    }
}
