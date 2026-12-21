package iped.rcp.app;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.core.di.annotations.Optional;
import org.eclipse.e4.core.services.events.IEventBroker;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.MUILabel;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.model.application.ui.menu.MDynamicMenuContribution;
import org.eclipse.e4.ui.model.application.ui.menu.MMenu;
import org.eclipse.e4.ui.model.application.ui.menu.MMenuElement;
import org.eclipse.e4.ui.model.application.ui.menu.MToolItem;
import org.eclipse.e4.ui.workbench.UIEvents;
import org.eclipse.e4.ui.workbench.lifecycle.PostContextCreate;
import org.eclipse.e4.ui.workbench.lifecycle.PreSave;
import org.eclipse.e4.ui.workbench.lifecycle.ProcessAdditions;
import org.eclipse.e4.ui.workbench.modeling.EModelService;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.equinox.app.IApplicationContext;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.MessageBox;
import org.eclipse.swt.widgets.Shell;
import org.osgi.framework.FrameworkUtil;
import org.osgi.service.event.EventHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.api.UiEventTopics;
import iped.rcp.app.settings.BrowserDataCleanupHandler;
import iped.rcp.app.settings.BrowserDataSettings;
import iped.rcp.app.startup.EarlyStartup;
import iped.rcp.app.theme.ThemeManager;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.LegacyIcons;
import iped.rcp.core.layout.LayoutReset;
import iped.rcp.core.processing.RecentCasesStore;
import iped.rcp.core.session.AnalysisApplication;
import iped.rcp.core.session.CaseOpenException;
import iped.rcp.core.session.CaseOpenMessages;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.EnginePlugins;
import iped.rcp.core.session.EngineTempFolder;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.MovedDataSources;
import iped.rcp.core.web.BrowserDataFolder;
import iped.utils.ExternalImageConverter;

/**
 * e4 lifecycle of the analysis product (T011): resolves which case to open
 * (program arguments or native folder dialog), opens the session before the
 * workbench renders — the native splash stays up during the load, replacing
 * the legacy {@code SplashScreenManager}/{@code StartUpControl} (FR-027) —
 * and disposes the session on shutdown.
 *
 * <p>
 * Accepted program arguments ({@link CaseArguments}, T177): one or more case
 * paths, as the {@code IPED-SearchApp} shim of a case passes its folder, and/or
 * {@code -multicases <dir-or-txt>} like {@code AppMain}, which itself takes no
 * case path (it opens the case its jar is in). A case path that does not exist
 * fails the boot with the localized error dialog; other options are ignored,
 * with the values of the e4 and test harness options.
 */
public class LifeCycle {

    private static final Logger LOGGER = LoggerFactory.getLogger(LifeCycle.class);

    /**
     * File ▸ Recent Cases submenu (feature 005, US2). It only holds a dynamic
     * menu contribution; its items are generated each time it opens.
     */
    private static final String RECENT_CASES_MENU_ID = "iped.rcp.app.menu.recentcases";

    /** The Hits part, created at startup (task T129). */
    private static final String HITS_PART_ID = "iped.rcp.viewers.part.hits";

    /**
     * Window/taskbar icon sizes (the analysis UI reuses the legacy
     * {@code search*} icon set shipped in iped-app under {@code iped/app/icon/},
     * since task T207 its copies in {@code icon/} of {@link LegacyIcons}; the
     * processing window uses the {@code process*} variant). SWT picks the best
     * match per surface from the supplied set.
     */
    private static final String[] APP_ICON_NAMES = { "search16.png", "search20.png", "search24.png", "search32.png",
            "search48.png", "search64.png" };

    /** Case event subscription that keeps the window title on the open case. */
    private IEventBroker titleBroker;
    private EventHandler titleHandler;

    @PostContextCreate
    void postContextCreate(IApplicationContext appContext, IEclipseContext context) {
        // T148: the early activator ran before the logging and kept what it
        // could not apply; the UI log configuration (T149) goes before this
        reportEarlyStartupProblem();

        // T229: the run folder a launcher of the fork (the IPED-SearchApp shims,
        // the "open analysis" button of the progress window) created in the
        // indexTemp and gave this JVM as its java.io.tmpdir goes once the
        // process ends, with or without a case, before the workspace area is
        // validated and before any failStartup below; the case open that
        // adopts it finds it handed over already (T156)
        EngineTempFolder.deleteRunFolderOfTheLauncherAfterExit();

        // T119: the analysis application marker of the legacy AppMain, read by
        // the parsers that log a missing engine plugin
        AnalysisApplication.mark();

        Display display = Display.getDefault();

        // T065: point the legacy engine localization resolver
        // (iped.localization.Messages) at the release localization/ folder
        // before any engine i18n runs (case open loads engine configs). From
        // inside the OSGi wrapper its jar-relative/working-dir heuristics fail
        // for an installed product; this reuses the RCP resolver (T009).
        Messages.exportEngineLocalizationDir();

        // Wire the bundled ImageMagick for the image viewer and the gallery
        // BEFORE the content viewers initialize (the preview viewer part builds
        // the ExternalImageConverter on its init thread at startup, before any
        // case opens, and the converter freezes its command line on first
        // construction).
        configureExternalImageConverter();

        // T128 (user decision DS-06(d)): the data folder of the web engine of the
        // SWT Browser (WebView2 on Windows) is ~/.iped/webview, out of the case,
        // set before the first Browser of the process, which creates the
        // WebView2 environment once per display (no property moves the
        // WebKitGTK folders on Linux: the default XDG ones stay)
        BrowserDataFolder.configure();

        // T208 (decision DS-06(d)): with View ▸ "Clear browser data on exit" on,
        // what an earlier exit could not delete of the data of the web engine
        // goes now, before the first Browser, unless another UI still uses it
        // (logged at WARN); the exit hands the data to a helper process
        if (BrowserDataSettings.isClearOnExit()) {
            BrowserDataFolder.cleanUpLeftovers(Display.getAppName());
        }

        // T050 (US6, FR-022): install drop-in third-party extensions BEFORE
        // the application model loads, so their fragment.e4xmi contributions
        // are in the extension registry when e4 processes model fragments. A
        // bad drop-in is logged and skipped — the product always boots.
        DropinBundleLoader.loadDropins(FrameworkUtil.getBundle(getClass()).getBundleContext());

        CaseArguments caseArgs = parseCaseArgs(appContext);
        String invalidCasePath = caseArgs.invalidCasePath().orElse(null);
        if (invalidCasePath != null) {
            // not a path on this system, so no session can try it: explained
            // like a case path that does not exist (T177)
            LOGGER.error("Could not open case session: invalid case path {}", invalidCasePath);
            failStartup(display, CaseOpenMessages.unavailable(invalidCasePath));
        }
        Path missingCasePath = caseArgs.missingCasePath().orElse(null);
        if (missingCasePath != null) {
            // a case path that does not exist, the first of several (T197):
            // the dialog the session shows for it, before the workspace area
            // below is validated (or, once T203 applies it, the per-case area
            // made) for cases that are not there; a missing case inside a case
            // list fails the same way in the session, below
            LOGGER.error("Could not open case session: case path not found {}", missingCasePath);
            failStartup(display, CaseOpenMessages.unavailable(missingCasePath.toString()));
        }
        List<Path> casePaths = caseArgs.casePaths();
        boolean hasCase = !casePaths.isEmpty();

        // Feature 005 (T005): when no case is passed at startup, boot the
        // workbench WITHOUT a case — the File menu (New/Open Case) is the entry
        // point — instead of forcing a folder dialog and exiting on cancel.

        // T043/T089/T202 (FR-017, research R5): every boot validates the
        // persisted layout of the workspace area it really uses, and no other,
        // against LAYOUT_VERSION, so an incompatible Application.e4xmi change
        // (new toolbar/menus) resets the stale workbench.xmi instead of hiding
        // the new model elements. That area is the one of an explicit -data,
        // with or without a case, or else the product's default instance area
        // (osgi.instance.area.default, ~/.iped/ui-workspaces/default). A case
        // boot without -data stays on that default area too, like the
        // menu-driven boot without a case: the per-case area of T043 waits for
        // the user's decision on DV-12 (T203). The log line of the resolver
        // says which area was validated and where it came from.
        if (hasCase) {
            WorkspaceLocationResolver.applyTo(casePaths);
        } else {
            WorkspaceLocationResolver.validateBootArea();
        }

        // T044 (FR-018, research R8): theme before the workbench shells are
        // created (win32 dark chrome is fixed at widget creation)
        ThemeManager.applyAtStartup(display, context);

        // T045/T124 (FR-019): the user scale (~/.iped/UiScale.txt) is applied
        // by EarlyStartup before the display exists (swt.autoScale). The
        // legacy UiScale that also set sun.java2d.uiScale for the bridged AWT
        // viewers is gone with the SWT/JFace-only UI (FR-031).

        if (hasCase) {
            ICaseSessionManager sessionManager = context.get(ICaseSessionManager.class);
            try {
                // Blocking on purpose: there is no workbench yet and the native
                // splash gives the startup feedback (FR-027). Runtime open of a
                // different case goes through the File menu and a Job (US1/US2).
                openCasesGivenAtStartup(sessionManager, casePaths);
            } catch (CaseOpenException e) {
                // logged by the open; the dialog explains the failure in the UI
                // language (T147), also for a case path that does not exist
                // (T177)
                failStartup(display, CaseOpenMessages.describe(e));
            }
        }
    }

    /**
     * Opens the cases given at startup, on the thread of the caller (the UI
     * thread of the boot, before the workbench renders), and records them in
     * Recent Cases. A failure goes to the log, the exception (technical
     * English) only there, and is thrown for the error dialog of the caller:
     * at ERROR with the stack, except the refusal that the user's Cancel of
     * the question about a moved data source container or Sleuthkit image
     * causes ({@link MovedDataSources#cancelledByUser}, task T264, inventory
     * CI-01), an action of the user logged at INFO without it, as the open
     * entries of the File menu log it. Public for the SWTBot test of task
     * T264, which runs it on the UI thread as the boot does.
     *
     * @param sessionManager the case session service
     * @param casePaths      the case paths of the program arguments
     * @throws CaseOpenException the failure of the open, already logged
     */
    public static void openCasesGivenAtStartup(ICaseSessionManager sessionManager, List<Path> casePaths)
            throws CaseOpenException {
        CaseSession session;
        try {
            session = sessionManager.open(casePaths);
        } catch (CaseOpenException e) {
            if (MovedDataSources.cancelledByUser(e)) {
                LOGGER.info("Case session not opened for {}: the user cancelled the question ({})", casePaths,
                        e.getMessage());
            } else {
                LOGGER.error("Could not open case session", e);
            }
            throw e;
        }
        recordRecentCase(casePaths, session);
    }

    /**
     * Localized labels of the static model elements (task T047, FR-020,
     * research R7): the e4 model cannot use the central catalogs through
     * {@code %key} (that mechanism reads per-bundle OSGI-INF/l10n), so labels
     * are applied here — also fixing labels persisted by a previous session
     * in another language (the restored model wins over Application.e4xmi).
     */
    private static final Map<String, String> MODEL_LABEL_KEYS = new LinkedHashMap<>();
    static {
        MODEL_LABEL_KEYS.put("iped.rcp.views.part.evidencetree", "TreeViewModel.RootName");
        MODEL_LABEL_KEYS.put("iped.rcp.views.part.categorytree", "CategoryTreeModel.RootName");
        MODEL_LABEL_KEYS.put("iped.rcp.views.part.bookmarktree", "BookmarksTreeModel.RootName");
        MODEL_LABEL_KEYS.put("iped.rcp.views.part.aifilters", "App.AIFilters");
        MODEL_LABEL_KEYS.put("iped.rcp.views.part.searchbar", "App.Search");
        MODEL_LABEL_KEYS.put("iped.rcp.views.part.results", "App.Table");
        MODEL_LABEL_KEYS.put("iped.rcp.views.part.gallery", "App.Gallery");
        MODEL_LABEL_KEYS.put("iped.rcp.viewers.part.preview", "RcpParts.Preview");
        MODEL_LABEL_KEYS.put("iped.rcp.viewers.part.text", "ContentViewer.TabText");
        MODEL_LABEL_KEYS.put("iped.rcp.viewers.part.metadata", "App.Metadata");
        MODEL_LABEL_KEYS.put("iped.rcp.viewers.part.hex", "RcpParts.Hex");
        MODEL_LABEL_KEYS.put("iped.rcp.viewers.part.hits", "App.Hits");
        MODEL_LABEL_KEYS.put("iped.rcp.specialized.part.map", "App.Map");
        MODEL_LABEL_KEYS.put("iped.rcp.specialized.part.timeline", "RcpParts.Timeline");
        MODEL_LABEL_KEYS.put("iped.rcp.views.part.auxtables", "RcpParts.RelatedItems");
        MODEL_LABEL_KEYS.put("iped.rcp.views.part.metadata", "App.Metadata");
        MODEL_LABEL_KEYS.put("iped.rcp.views.part.filterspanel", "App.appliedFilters");
        MODEL_LABEL_KEYS.put("iped.rcp.app.menu.file", "RcpMenu.File");
        MODEL_LABEL_KEYS.put("iped.rcp.app.menuitem.newcase", "RcpMenu.NewCase");
        MODEL_LABEL_KEYS.put("iped.rcp.app.menuitem.opencase", "RcpMenu.OpenCase");
        MODEL_LABEL_KEYS.put(RECENT_CASES_MENU_ID, "RcpMenu.RecentCases");
        // Top toolbar items reuse the File-menu labels (same commands)
        MODEL_LABEL_KEYS.put("iped.rcp.app.toolitem.newcase", "RcpMenu.NewCase");
        MODEL_LABEL_KEYS.put("iped.rcp.app.toolitem.opencase", "RcpMenu.OpenCase");
        MODEL_LABEL_KEYS.put("iped.rcp.app.menuitem.manageprofiles", "RcpMenu.ManageProfiles");
        MODEL_LABEL_KEYS.put("iped.rcp.app.menuitem.exit", "RcpMenu.Exit");
        MODEL_LABEL_KEYS.put("iped.rcp.app.menu.view", "RcpMenu.View");
        MODEL_LABEL_KEYS.put("iped.rcp.app.menu.theme", "RcpMenu.Theme");
        MODEL_LABEL_KEYS.put("iped.rcp.app.menuitem.theme.system", "RcpMenu.Theme.System");
        MODEL_LABEL_KEYS.put("iped.rcp.app.menuitem.theme.light", "RcpMenu.Theme.Light");
        MODEL_LABEL_KEYS.put("iped.rcp.app.menuitem.theme.dark", "RcpMenu.Theme.Dark");
        MODEL_LABEL_KEYS.put("iped.rcp.app.menuitem.uiscale", "RcpMenu.UiScale");
        MODEL_LABEL_KEYS.put(BrowserDataCleanupHandler.MENU_ITEM_ID, "RcpMenu.ClearBrowserDataOnExit");
        MODEL_LABEL_KEYS.put("iped.rcp.app.menu.help", "RcpMenu.Help");
        // T127: Help ▸ Help, the label of the legacy Help button (App.java:552)
        MODEL_LABEL_KEYS.put("iped.rcp.app.menuitem.help", "App.Help");
        MODEL_LABEL_KEYS.put("iped.rcp.app.menuitem.about", "RcpMenu.About");
    }

    @ProcessAdditions
    void processAdditions(MApplication application, EModelService modelService,
            @Optional IEventBroker eventBroker) {
        purgeGeneratedRecentCaseItems(application, modelService);
        localizeModelLabels(application, modelService);
        ThemeManager.syncMenuSelection(application, modelService);
        // T208: the check of "Clear browser data on exit" shows the user's file
        BrowserDataCleanupHandler.syncMenuSelection(application, modelService);
        applyWindowIcons(application);
        createHitsPartAtStartup(application, eventBroker);
        // T114: closing the main window asks the legacy question while a BFAC
        // submission runs (File > Exit asks it in the QuitHandler)
        ExitConfirmation.installAtStartup(application, eventBroker);
        // T153: the default arrangement "Restore layout" puts the parts back in
        LayoutReset.keepDefault(application, modelService);

        ICaseSessionManager sessionManager = application.getContext().get(ICaseSessionManager.class);
        if (sessionManager == null) {
            // The OSGi DS services are not registered — typically the Service-Component
            // header was stripped from a bundle manifest (see iped.rcp.core/META-INF).
            // Don't crash the whole workbench on boot; log so it stays diagnosable.
            LOGGER.error("ICaseSessionManager not available (OSGi DS not registered?); skipping window title setup");
            return;
        }
        // also replaces a title restored from a previous run's workbench.xmi
        updateWindowTitle(application, sessionManager);
        followCaseSession(application, sessionManager, eventBroker);
    }

    /**
     * Keeps the window title on the open case: the case can change at runtime
     * (File ▸ Open Case, Recent Cases, the near-live open after New Case).
     * The broker delivers these subscriptions on the UI thread. The handler
     * reads the session state instead of the event payload, so the title ends
     * on the current case whatever the delivery order.
     */
    private void followCaseSession(MApplication application, ICaseSessionManager sessionManager,
            IEventBroker eventBroker) {
        if (eventBroker == null) {
            LOGGER.warn("No event broker: the window title will not follow case changes");
            return;
        }
        EventHandler handler = event -> updateWindowTitle(application, sessionManager);
        for (String topic : List.of(UiEventTopics.CASE_OPENED, UiEventTopics.CASE_CLOSED,
                UiEventTopics.CASE_RELOADED)) {
            eventBroker.subscribe(topic, handler);
        }
        titleBroker = eventBroker;
        titleHandler = handler;
    }

    /**
     * Creates the Hits part once the workbench is up, without showing it (task
     * T129, inventory VW-01): e4 creates the parts of a stack only when they
     * are first shown, while the legacy Hits dock existed from the start and
     * showed the number of hits of the selected item in its title even behind
     * another tab. Created, the part follows the selection as the dock did.
     */
    private static void createHitsPartAtStartup(MApplication application, IEventBroker eventBroker) {
        if (eventBroker == null) {
            return;
        }
        eventBroker.subscribe(UIEvents.UILifeCycle.APP_STARTUP_COMPLETE, new EventHandler() {
            @Override
            public void handleEvent(org.osgi.service.event.Event event) {
                eventBroker.unsubscribe(this);
                for (MWindow window : application.getChildren()) {
                    IEclipseContext windowContext = window.getContext();
                    EPartService parts = windowContext == null ? null : windowContext.get(EPartService.class);
                    if (parts == null || parts.findPart(HITS_PART_ID) == null) {
                        continue;
                    }
                    try {
                        parts.showPart(HITS_PART_ID, PartState.CREATE);
                    } catch (RuntimeException e) {
                        LOGGER.warn("Could not create the Hits part at startup", e);
                    }
                }
            }
        });
    }

    private static void updateWindowTitle(MApplication application, ICaseSessionManager sessionManager) {
        CaseSession session = sessionManager.getSession();
        String title = WindowTitle.of(session != null ? session.getCasePaths() : List.of());
        for (MWindow window : application.getChildren()) {
            if (!title.equals(window.getLabel())) {
                window.setLabel(title);
            }
        }
    }

    /**
     * Drops Recent Cases items left over in a restored {@code workbench.xmi}
     * (feature 005, US2). The items are generated by a dynamic menu
     * contribution each time the submenu opens and are persisted with the rest
     * of the model, but e4 only removes the items generated in the current
     * session, so restored copies would show up next to the fresh ones.
     * Everything but the dynamic contribution itself goes before the menu
     * renders.
     */
    private static void purgeGeneratedRecentCaseItems(MApplication application, EModelService modelService) {
        for (MMenu menu : modelService.findElements(application, RECENT_CASES_MENU_ID, MMenu.class, null,
                EModelService.ANYWHERE | EModelService.IN_MAIN_MENU)) {
            menu.getChildren().removeIf(child -> !(child instanceof MDynamicMenuContribution));
        }
    }

    /**
     * Records the case opened from the program arguments in Recent Cases
     * (feature 005, T021), like the File-menu opens do, so a case started
     * through the {@code IPED-SearchApp} shim or {@code -multicases} can be
     * reopened later from the standalone launcher. Records what was passed (a
     * case folder, a multicase folder or a case list), never the resolved
     * sub-cases. Small local write; a failure is logged and never stops the
     * boot.
     */
    private static void recordRecentCase(List<Path> casePaths, CaseSession session) {
        try {
            RecentCasesStore.createDefault().recordOpened(casePaths, session.getCasePaths());
        } catch (RuntimeException e) {
            LOGGER.warn("Could not record the startup case in Recent Cases", e);
        }
    }

    /**
     * Logs what the {@link EarlyStartup} activator could not apply (task
     * T148): it maps the UI scale setting before SWT, the engine and the
     * logging load, so it keeps its failure instead of printing it on the
     * console. The boot went on with native scaling.
     */
    private static void reportEarlyStartupProblem() {
        // the problem names the file; resolving it again could fail the same way
        EarlyStartup.takeStartupProblem()
                .ifPresent(problem -> LOGGER.warn("UI scale setting not applied, native scaling used", problem));
    }

    private void localizeModelLabels(MApplication application, EModelService modelService) {
        for (Map.Entry<String, String> entry : MODEL_LABEL_KEYS.entrySet()) {
            String label = Messages.getString(entry.getValue());
            for (MPart part : modelService.findElements(application, entry.getKey(), MPart.class, null)) {
                part.setLabel(label);
            }
            // The main menu lives on the window outside any perspective, so the
            // default search scope (ANYWHERE, which covers perspectives -> parts)
            // misses it; IN_MAIN_MENU is required or the menu labels stay in the
            // e4xmi (English) default regardless of locale.
            for (MMenuElement menu : modelService.findElements(application, entry.getKey(), MMenuElement.class, null,
                    EModelService.ANYWHERE | EModelService.IN_MAIN_MENU)) {
                if (menu instanceof MUILabel labeled) {
                    labeled.setLabel(label);
                }
            }
            // Toolbar items live in the window trim, outside perspectives and
            // the main menu — IN_TRIM is required to reach them.
            for (MToolItem item : modelService.findElements(application, entry.getKey(), MToolItem.class, null,
                    EModelService.ANYWHERE | EModelService.IN_TRIM)) {
                item.setLabel(label);
                item.setTooltip(label);
            }
        }
    }

    /**
     * Sets the IPED icon on the workbench window(s) — title bar and taskbar.
     * Pure e4 has no application icon, and the window {@code iconURI} takes a
     * single image, so the whole legacy set (the copies of {@link LegacyIcons},
     * task T207) is loaded and applied directly to the Shell, which picks the
     * best size per surface. The window widget is created after this lifecycle
     * hook, so the application is applied on the UI thread once the event loop
     * starts.
     */
    private void applyWindowIcons(MApplication application) {
        Display display = Display.getDefault();
        Image[] icons = loadAppIcons(display);
        if (icons.length == 0) {
            return;
        }
        display.asyncExec(() -> {
            boolean applied = false;
            for (MWindow window : application.getChildren()) {
                if (window.getWidget() instanceof Shell shell && !shell.isDisposed()) {
                    shell.setImages(icons);
                    shell.addDisposeListener(e -> disposeImages(icons));
                    applied = true;
                }
            }
            if (!applied) {
                // window not rendered yet (unexpected ordering): fall back to
                // the top-level shells present, then avoid leaking the images
                Shell[] shells = display.getShells();
                if (shells.length > 0) {
                    shells[0].setImages(icons);
                    shells[0].addDisposeListener(e -> disposeImages(icons));
                } else {
                    disposeImages(icons);
                }
            }
        });
    }

    /** Loads the {@link #APP_ICON_NAMES} set from the copies of the legacy art ({@link LegacyIcons}). */
    private Image[] loadAppIcons(Display display) {
        List<Image> images = new ArrayList<>();
        for (String name : APP_ICON_NAMES) {
            try (InputStream is = LegacyIcons.open(LegacyIcons.ICON + '/' + name)) {
                if (is != null) {
                    images.add(new Image(display, is));
                }
            } catch (Exception e) {
                LOGGER.debug("Could not load application icon '{}'", name, e);
            }
        }
        return images.toArray(new Image[0]);
    }

    private static void disposeImages(Image[] images) {
        for (Image image : images) {
            if (image != null && !image.isDisposed()) {
                image.dispose();
            }
        }
    }

    @PreSave
    void preSave(IEclipseContext context) {
        // the workbench is going away: the closing session must not retitle it
        if (titleBroker != null) {
            titleBroker.unsubscribe(titleHandler);
            titleBroker = null;
            titleHandler = null;
        }
        // Runs when the model is persisted on shutdown. Good enough while no
        // part holds the session; T012 moves disposal after workbench stop
        // with the case/CLOSED event ordering.
        ICaseSessionManager sessionManager = context.get(ICaseSessionManager.class);
        if (sessionManager != null) {
            sessionManager.close();
        }
        // the fragment of the engine plugins is not kept for the next start (T119)
        EnginePlugins.detach();
        // the SleuthkitServer processes of this JVM stop now (T221), and the
        // engine temporary folder of this JVM (iped-temp<n>) goes once the
        // process ends, as the legacy Bootstrap deleted the one of its child (T156)
        EngineTempFolder.releaseAtExit();
        releaseBrowserDataAtExit();
    }

    /**
     * The data of the web engine of the {@code Browser} goes once this process
     * ends, when the user turned View ▸ "Clear browser data on exit" on (task
     * T208, decision DS-06(d)): a helper process deletes it then, unless
     * another UI uses it; what it leaves goes at the next start. Read at the
     * exit: the item may have changed during the session.
     */
    private static void releaseBrowserDataAtExit() {
        if (BrowserDataSettings.isClearOnExit()) {
            BrowserDataFolder.deleteAfterExit(Display.getAppName());
        }
    }

    /**
     * The cases given on the command line (T177). AppMain takes no case path
     * (it opens the case its jar is in); this UI takes them as the
     * {@code IPED-SearchApp} shim passes them, and {@code -multicases} like
     * AppMain. The parsing lives in {@link CaseArguments}, which runs without
     * a workbench, so the parity harness checks it headlessly.
     */
    private static CaseArguments parseCaseArgs(IApplicationContext appContext) {
        Object args = appContext.getArguments().get(IApplicationContext.APPLICATION_ARGS);
        return CaseArguments.parse(args instanceof String[] values ? values : null);
    }

    /**
     * Shows why the case given at startup cannot be opened and ends the
     * process: there is no workbench yet, and this boot was asked for that
     * case (T147, T177).
     */
    private static void failStartup(Display display, String message) {
        showError(display, message);
        EnginePlugins.detach();
        // a case load that failed may have loaded the engine configuration
        // (T156); no content was read, but the exit is the same as the
        // workbench's: no SleuthkitServer of this JVM outlives it (T221)
        EngineTempFolder.releaseAtExit();
        // nor the data of the web engine, when the user asked so (T208)
        releaseBrowserDataAtExit();
        System.exit(1);
    }

    private static void showError(Display display, String message) {
        Shell shell = new Shell(display);
        try {
            MessageBox box = new MessageBox(shell, SWT.ICON_ERROR | SWT.OK);
            box.setText(Messages.getString("AppLifeCycle.openError.title"));
            box.setMessage(message != null ? message : "");
            box.open();
        } finally {
            shell.dispose();
        }
    }

    /**
     * Wires the {@link ExternalImageConverter} system properties for the
     * image viewer of the Preview and the gallery thumbnailer (the headless
     * image boundary {@code iped.rcp.core.awt.AwtImages}, which creates the
     * converter on first use). During processing this is
     * done by {@code ImageThumbTask.init()}, which never runs in the analysis
     * UI; without it the converter is built with an empty tool path, so bare
     * {@code magick} (not on the Equinox launcher PATH) fails and every image
     * conversion errors out. Must run here — before the content viewers build
     * their converter at startup (it freezes its command line on first
     * construction) — so it cannot rely on an open case; the bundled tool is
     * resolved relative to the Equinox install area. Density/timeout defaults
     * already match {@code ImageThumbTaskConfig}; existing {@code -DextImgConv.*}
     * overrides are preserved.
     */
    private void configureExternalImageConverter() {
        if (System.getProperty("os.name", "").toLowerCase().startsWith("windows")) {
            File root = resolveBundledToolsRoot();
            if (root != null) {
                setIfAbsent(ExternalImageConverter.winToolPathPrefixProp, root.getAbsolutePath());
                setIfAbsent(ExternalImageConverter.enabledProp, "true");
                LOGGER.info("ExternalImageConverter tool path prefix: {}", root.getAbsolutePath());
            } else {
                // bundled ImageMagick not found: leave the converter disabled so
                // the viewers fall back to ImageIO silently instead of flooding
                // the log trying to run a missing command
                LOGGER.warn("Bundled tools/imagemagick not found from the install area; "
                        + "the image viewer/gallery will use ImageIO only");
            }
        } else {
            // Linux ships ImageMagick as a system package on PATH (no tool path
            // prefix), mirroring ImageThumbTask which only sets the prefix on Windows
            setIfAbsent(ExternalImageConverter.enabledProp, "true");
        }
    }

    private static void setIfAbsent(String key, String value) {
        if (System.getProperty(key) == null) {
            System.setProperty(key, value);
        }
    }

    /**
     * Resolves the install root that ships {@code tools/imagemagick}, relative
     * to the Equinox install area: in the product the tools folder is a sibling
     * of the {@code ui/} install dir, and in the self-contained case
     * ({@code <case>/iped/ui}) the parent {@code <case>/iped} also holds it.
     * Returns the first candidate where the folder actually exists, or
     * {@code null} when neither does.
     */
    private File resolveBundledToolsRoot() {
        String installArea = System.getProperty("osgi.install.area");
        File install = installArea != null ? areaUrlToFile(installArea) : null;
        if (install == null) {
            return null;
        }
        String toolSubDir = "tools" + File.separator + "imagemagick";
        for (File candidate : new File[] { install.getParentFile(), install }) {
            if (candidate != null && new File(candidate, toolSubDir).isDirectory()) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * Converts an Equinox area URL ({@code osgi.install.area}) to a file.
     * Equinox does not URL-encode these values, so they are parsed as plain
     * paths after the {@code file:} scheme (mirrors the localization resolver).
     */
    private static File areaUrlToFile(String areaUrl) {
        String path = areaUrl.trim();
        if (path.startsWith("file:")) {
            path = path.substring("file:".length());
        }
        // file:/C:/... form — strip the leading slash before the drive letter
        if (path.length() > 2 && path.charAt(0) == '/' && path.charAt(2) == ':') {
            path = path.substring(1);
        }
        File file = new File(path);
        return file.isDirectory() ? file : null;
    }
}
