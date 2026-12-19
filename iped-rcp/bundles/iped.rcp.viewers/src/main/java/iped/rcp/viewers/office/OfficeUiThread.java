package iped.rcp.viewers.office;

import org.eclipse.swt.widgets.Display;

/**
 * The guard of the threading rule of the Office viewer (task T095): no UNO call
 * and no blocking start of the office on the UI thread. On Windows the window
 * that {@code soffice} creates as a child of an SWT control sends synchronous
 * messages to the UI thread, so a UI thread that waits for a UNO call can
 * deadlock (research R15.9).
 */
final class OfficeUiThread {

    private OfficeUiThread() {
    }

    /** Whether the calling thread is the UI thread of a display. */
    static boolean isUiThread() {
        return Display.getCurrent() != null;
    }

    /**
     * @param what what the caller was about to do, for the message
     * @throws IllegalStateException on the UI thread
     */
    static void requireNotUiThread(String what) {
        if (isUiThread()) {
            throw new IllegalStateException("Office viewer: never " + what + " on the UI thread"); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }
}
