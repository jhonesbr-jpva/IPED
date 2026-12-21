package iped.rcp.app.settings;

import java.io.IOException;

import org.eclipse.e4.core.di.annotations.Execute;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.menu.MMenuItem;
import org.eclipse.e4.ui.workbench.modeling.EModelService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * View ▸ "Clear browser data on exit" (task T208; user decision DS-06(d) of
 * 2026-12-08; inventory MP-12, DV-91): a check item, after "UI Scale...", that
 * records the user's choice ({@link BrowserDataSettings},
 * {@code ~/.iped/UiBrowserData.txt}, off by default). With it on, the exit of
 * the UI hands the data of the web engine of the {@code Browser} (cookies,
 * cache and the rest of its profile) to a helper process that deletes it once
 * the UI ended, unless another UI uses it ({@code BrowserDataFolder}); off,
 * the data stays for the next session. The map tiles are not in it: they come
 * through the local tile delivery of the map, with {@code no-store} (task
 * T137; DV-133 (d)). The e4 renderer
 * sets the selected state of the item from its widget before the handler
 * runs; the start of the UI sets it from the file ({@link #syncMenuSelection}),
 * which the other UIs of the user share.
 */
public class BrowserDataCleanupHandler {

    /** Element id of the menu item ({@code Application.e4xmi}). */
    public static final String MENU_ITEM_ID = "iped.rcp.app.menuitem.clearbrowserdata"; //$NON-NLS-1$

    private static final Logger LOGGER = LoggerFactory.getLogger(BrowserDataCleanupHandler.class);

    @Execute
    public void execute(MMenuItem item) {
        boolean clear = item.isSelected();
        try {
            BrowserDataSettings.setClearOnExit(clear);
            LOGGER.info("Clear browser data on exit: {} ({})", clear ? "on" : "off", BrowserDataSettings.file()); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        } catch (IOException | RuntimeException e) {
            // the item shows what the file says, as at the next start
            LOGGER.error("Could not save the browser data cleanup setting to {}", BrowserDataSettings.file(), e); //$NON-NLS-1$
            item.setSelected(BrowserDataSettings.isClearOnExit());
        }
    }

    /**
     * Sets the selected state of the menu item from the user's choice: at
     * startup, over the state a previous session persisted in the model (the
     * file is shared by the UIs of the user). The item lives in the main menu,
     * which the default search scope of the model service misses.
     */
    public static void syncMenuSelection(MApplication application, EModelService modelService) {
        boolean clear = BrowserDataSettings.isClearOnExit();
        for (MMenuItem item : modelService.findElements(application, MENU_ITEM_ID, MMenuItem.class, null,
                EModelService.ANYWHERE | EModelService.IN_MAIN_MENU)) {
            item.setSelected(clear);
        }
    }
}
