package iped.rcp.viewers.html;

import org.eclipse.e4.core.di.annotations.CanExecute;
import org.eclipse.e4.core.di.annotations.Execute;
import org.eclipse.e4.core.di.annotations.Optional;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;

/**
 * Handler of Help ▸ Help (task T127, inventory VW-21; the legacy Help button
 * of the top panel, {@code App.java:552}, {@code AppListener.java:157-160}):
 * the help page of the open case in the preview ({@link ViewerLoadCoordinator#showCaseHelp}),
 * with the preview part brought to the front unless the viewer is fixed, as
 * the legacy {@code ViewerController.loadFile} brought the dock of the viewer
 * of the page to the front ({@code ViewerController.java:248-263}), without
 * taking the focus. Enabled while a case is open.
 */
public class ShowHelpHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(ShowHelpHandler.class);

    /** Element id of the preview part in the application model. */
    static final String PREVIEW_PART_ID = "iped.rcp.viewers.part.preview"; //$NON-NLS-1$

    @CanExecute
    public boolean canExecute(@Optional ICaseSessionManager sessions) {
        return sessions != null && sessions.getSession() != null;
    }

    @Execute
    public void execute(MWindow window, @Optional EPartService parts) {
        ViewerLoadCoordinator coordinator = ViewerLoadCoordinator.forWindow(window);
        if (!coordinator.showCaseHelp()) {
            return;
        }
        if (parts != null && !coordinator.isViewerFixed() && parts.findPart(PREVIEW_PART_ID) != null) {
            try {
                parts.showPart(PREVIEW_PART_ID, PartState.VISIBLE);
            } catch (RuntimeException e) {
                LOGGER.warn("Could not bring the preview to the front for the help page", e); //$NON-NLS-1$
            }
        }
    }
}
