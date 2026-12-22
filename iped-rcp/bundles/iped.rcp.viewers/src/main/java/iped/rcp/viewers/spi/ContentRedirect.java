package iped.rcp.viewers.spi;

import java.util.function.Predicate;

import org.eclipse.core.runtime.IProgressMonitor;

/**
 * Optional capability of a {@link ContentViewer} that shows, for some inputs,
 * the content of another item through the other viewers of its multi-viewer
 * (task T095): the referenced file viewer, the legacy
 * {@code ReferencedFileViewer}, which loaded the content of the referenced item
 * into the {@code MultiViewer} that held it, so that the viewer of that content
 * showed it in place of the referencing item
 * ({@code ReferencedFileViewer.java:138-146}).
 *
 * <p>
 * When the multi-viewer elects such a viewer for an input, it calls
 * {@link #redirect} in its load Job, before any {@code prepare}. An input given
 * back is elected, prepared and shown in place of the original one by the
 * viewer the multi-viewer elects for it — under the same stamp, so every check
 * of the current input still applies to the original input; {@code null} keeps
 * the original input in this viewer, which prepares and shows it as usual.
 * Once an input given back stops being shown (a newer input, a clear, the
 * dispose of the multi-viewer) or is dropped before it was shown (a superseded
 * load), the multi-viewer hands it to {@link #released}, so the viewer can
 * release what it resolved for it.
 */
public interface ContentRedirect {

    /**
     * The input to show instead of {@code input}, or {@code null} to show
     * {@code input} in this viewer. Called in the load Job, never on the UI
     * thread; must not touch widgets.
     *
     * @param input     the input this viewer was elected for
     * @param supported whether a viewer of the multi-viewer renders a view type
     *                  (this viewer included, as the legacy
     *                  {@code MultiViewer.isSupportedType})
     * @param monitor   the monitor of the load
     * @return the input to show instead, with the stamp of {@code input}, or
     *         {@code null}
     * @throws Exception any failure: the multi-viewer logs it and shows nothing
     *                   for {@code input}
     */
    ViewerInput redirect(ViewerInput input, Predicate<String> supported, IProgressMonitor monitor) throws Exception;

    /**
     * The view type of the content {@link #redirect} found for {@code input}
     * and kept from the multi-viewer because none of its viewers renders it,
     * or {@code null}: a viewer registered later that renders it changes what
     * shows for the input ({@code SwtMultiViewer.mayChange}). UI thread.
     *
     * @param input an input this viewer shows itself
     */
    default String unsupportedType(ViewerInput input) {
        return null;
    }

    /**
     * An input {@link #redirect} gave back is no longer shown, or was never
     * shown. Any thread; must not touch widgets.
     *
     * @param redirected the input given back
     */
    void released(ViewerInput redirected);
}
