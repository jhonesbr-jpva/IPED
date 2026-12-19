package iped.rcp.viewers.office;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * The {@link OfficeFrame} that {@link OfficeRuntime#embed} returns: the frame of
 * the UNO side behind the threading guard of the viewer (task T095), so a UNO
 * call of a frame on the UI thread throws {@link IllegalStateException} instead
 * of risking the deadlock with the window of the office (research R15.9). The
 * guard lives on the bundle side: the UNO side has no SWT.
 */
final class GuardedOfficeFrame implements OfficeFrame {

    private final OfficeFrame frame;

    GuardedOfficeFrame(OfficeFrame frame) {
        this.frame = frame;
    }

    @Override
    public OfficeDocumentState load(URI file, String filterName, String filterOptions, boolean writable)
            throws IOException {
        OfficeUiThread.requireNotUiThread("load an office document"); //$NON-NLS-1$
        return frame.load(file, filterName, filterOptions, writable);
    }

    @Override
    public int highlight(List<String> terms, BooleanSupplier cancelled) {
        OfficeUiThread.requireNotUiThread("highlight an office document"); //$NON-NLS-1$
        return frame.highlight(terms, cancelled);
    }

    @Override
    public boolean showHit(int index) {
        OfficeUiThread.requireNotUiThread("show a hit of an office document"); //$NON-NLS-1$
        return frame.showHit(index);
    }

    @Override
    public OfficeView view() {
        OfficeUiThread.requireNotUiThread("read the view of an office document"); //$NON-NLS-1$
        return frame.view();
    }

    @Override
    public List<OfficeHit> describeHits() {
        OfficeUiThread.requireNotUiThread("read the hits of an office document"); //$NON-NLS-1$
        return frame.describeHits();
    }

    @Override
    public OfficeDocumentState loadBlank() throws IOException {
        OfficeUiThread.requireNotUiThread("load the blank office document"); //$NON-NLS-1$
        return frame.loadBlank();
    }

    @Override
    public OfficeDocumentState state() {
        OfficeUiThread.requireNotUiThread("read the state of an office document"); //$NON-NLS-1$
        return frame.state();
    }

    @Override
    public OfficeLayoutState adjustLayout() {
        OfficeUiThread.requireNotUiThread("adjust the layout of an office frame"); //$NON-NLS-1$
        return frame.adjustLayout();
    }

    @Override
    public boolean isSlideShowRunning() {
        OfficeUiThread.requireNotUiThread("read the slide show of an office document"); //$NON-NLS-1$
        return frame.isSlideShowRunning();
    }

    @Override
    public byte[] snapshot() {
        OfficeUiThread.requireNotUiThread("take an image of an office frame"); //$NON-NLS-1$
        return frame.snapshot();
    }

    @Override
    public void setVisible(boolean visible) {
        OfficeUiThread.requireNotUiThread("show or hide an office frame"); //$NON-NLS-1$
        frame.setVisible(visible);
    }

    @Override
    public long windowHandle() {
        OfficeUiThread.requireNotUiThread("read the window of an office frame"); //$NON-NLS-1$
        return frame.windowHandle();
    }

    @Override
    public void dispose() {
        OfficeUiThread.requireNotUiThread("dispose an office frame"); //$NON-NLS-1$
        frame.dispose();
    }
}
