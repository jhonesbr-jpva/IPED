package iped.rcp.viewers.part;

import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.IPartListener;
import org.eclipse.jface.action.Action;
import org.eclipse.jface.action.ActionContributionItem;
import org.eclipse.jface.action.IAction;
import org.eclipse.jface.action.ToolBarManager;
import org.eclipse.jface.resource.ImageDescriptor;
import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTError;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.ImageTransfer;
import org.eclipse.swt.dnd.Transfer;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;
import org.eclipse.swt.widgets.ToolBar;
import org.eclipse.swt.widgets.ToolItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.i18n.Messages;
import iped.rcp.viewers.SwtMultiViewer;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.HitNavigator;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.views.ResultMenu;
import iped.utils.LocalizedFormat;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;

/**
 * SWT base of the content-viewer parts (task T126, FR-011/FR-031): each viewer
 * part (Preview now; Text, Hex and Metadata from tasks T129-T131) is a
 * top-level e4 part with a {@link SwtMultiViewer} fed by the window's
 * {@link ViewerLoadCoordinator}, and no AWT/Swing/JavaFX. It replaces the
 * bridged {@code AbstractBridgedViewerPart} and keeps its disciplines:
 * <ul>
 * <li><b>echo guard</b>: an input coming from a selection this part made is
 * ignored ({@code AbstractBridgedViewerPart.java:162-185});</li>
 * <li><b>stamps</b>: every input carries the coordinator stamp, and a load
 * that finishes after a newer input arrived is dropped
 * ({@code :86-89,177,191-198});</li>
 * <li><b>visibility gating</b>: only the visible tab loads, through an
 * {@link IPartListener}, like the legacy {@code ViewerController} that only
 * loaded the showing docks ({@code :120-132,258-260,335-368}); a hidden part
 * drops the content of a superseded input, as the legacy controller cleared
 * the docks that were not showing; a part may opt in to load while hidden
 * ({@link #loadsWhenHidden}, the Text part when there are hits, inventory
 * VW-36);</li>
 * <li><b>replay</b> of the input selected before the part existed: the
 * coordinator gives a new listener its current state ({@code :98-105,151-155}).</li>
 * </ul>
 * The content is loaded in a Job by the viewer's {@code prepare} and shown on
 * the UI thread; there is no EDT any more (the bridged base loaded on the EDT,
 * task T092, superseded by this one).
 *
 * <p>
 * Chrome (inventory VW-25; legacy dock actions, {@code App.java:1136-1222}),
 * built in code with a JFace {@link ToolBarManager}, without model changes:
 * previous/next hit enabled by the legacy rule
 * ({@code ViewerController.java:302-331}), "fix viewer" (shared by all viewer
 * parts through the coordinator), show/hide the viewer toolbar and, where the
 * part enables them, the in-viewer search ("N/M") and "copy viewer image".
 * Labels come from the legacy keys {@code ViewerController.*},
 * {@code MenuClass.SearchInViewer} and {@code MenuClass.CopyViewerImage}.
 */
public abstract class AbstractViewerPart implements ViewerHost {

    private static final Logger LOGGER = LoggerFactory.getLogger(AbstractViewerPart.class);

    /** SWTBot widget id key. */
    public static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key"; //$NON-NLS-1$

    /** Widget-id suffixes of the chrome (full id: {@link #widgetId(String)}). */
    public static final String PIN = "pin"; //$NON-NLS-1$
    public static final String PREV_HIT = "prevhit"; //$NON-NLS-1$
    public static final String NEXT_HIT = "nexthit"; //$NON-NLS-1$
    public static final String TOOLBAR = "toolbar"; //$NON-NLS-1$
    public static final String SEARCH = "search"; //$NON-NLS-1$
    public static final String COPY = "copy"; //$NON-NLS-1$
    public static final String CHROME = "chrome"; //$NON-NLS-1$
    public static final String SEARCH_TEXT = "search.text"; //$NON-NLS-1$
    public static final String SEARCH_HITS = "search.hits"; //$NON-NLS-1$
    public static final String SEARCH_PREV = "search.prev"; //$NON-NLS-1$
    public static final String SEARCH_NEXT = "search.next"; //$NON-NLS-1$

    private static final String PART_ID_PREFIX = "iped.rcp.viewers.part."; //$NON-NLS-1$

    @Inject
    private MPart part;

    @Inject
    private MWindow window;

    @Inject
    private EPartService partService;

    @Inject
    private IEclipseContext context;

    private Display display;
    private ViewerLoadCoordinator coordinator;
    private final ViewerLoadCoordinator.Listener coordinatorListener = new CoordinatorListener();
    private IPartListener partListener;
    private SwtMultiViewer viewers;
    private final ViewerIcons icons = new ViewerIcons();
    private ToolBarManager chrome;
    private Action pinAction;
    private Action prevAction;
    private Action nextAction;
    private Action toolbarAction;
    private Action searchAction;
    private Action copyAction;
    private Composite searchRow;
    private Text searchText;
    private Label searchHits;
    private long searchToken;

    /** Visible-tab flag; UI thread only. */
    private boolean partVisible;
    /** Latest input of the coordinator for this part. */
    private ViewerInput latest;
    /** The coordinator is resolving a newer selection: show nothing meanwhile. */
    private boolean pending;
    /** Stamp of the last input handed to the multi-viewer. */
    private long renderedStamp = -1;
    /**
     * The in-viewer search button was pressed since the part last loaded or was
     * shown again: previous/next stay off meanwhile. The legacy button disabled
     * them on every press, opening or closing the search
     * ({@code App.java:1172-1173}), and only the next
     * {@code ViewerController.updateViewer} — a load, or the dock shown again
     * ({@code App.java:1146-1162}) — applied the rule again.
     */
    private boolean hitNavigationSuspended;
    private boolean disposed;
    /**
     * Takes this part's "copy viewer image" out of the results context menu
     * (task T153), or {@code null} when the part has none.
     */
    private Runnable stopCopyFromMenu;

    @PostConstruct
    public final void createPartControl(Composite parent) {
        display = parent.getDisplay();
        GridLayout layout = new GridLayout(1, false);
        layout.marginWidth = 0;
        layout.marginHeight = 0;
        layout.verticalSpacing = 0;
        parent.setLayout(layout);

        createChrome(parent);
        if (hasSearchInViewer()) {
            createSearchRow(parent);
        }
        Composite area = new Composite(parent, SWT.NONE);
        area.setLayout(new FillLayout());
        area.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        viewers = new SwtMultiViewer(area, this, new MultiViewerOwner(), contentRole());
        viewers.getControl().setData(SWTBOT_KEY, widgetId("viewers")); //$NON-NLS-1$
        registerViewers(viewers);

        if (partService != null) {
            try {
                partVisible = partService.isPartVisible(part);
            } catch (RuntimeException e) {
                partVisible = true; // be permissive rather than stuck blank
            }
            partListener = new VisibilityListener();
            partService.addPartListener(partListener);
        } else {
            partVisible = true;
        }

        coordinator = ViewerLoadCoordinator.forWindow(window);
        // replays the current state: the selection may predate this part
        coordinator.addListener(coordinatorListener);
        updateChrome();
        if (hasCopyImage()) {
            // the "copy viewer image" of the results context menu does what
            // the chrome button does (task T153, legacy MenuListener.java:360-362)
            stopCopyFromMenu = ResultMenu.registerViewerImageCopier(new ResultMenu.ViewerImageCopier() {
                @Override
                public boolean canCopy() {
                    // the rule of the button, on a part on the screen
                    return !disposed && viewers.currentViewer() != null && isOnScreen();
                }

                @Override
                public void copy() {
                    copyViewerImage();
                }
            });
        }
    }

    // ------------------------------------------------------------------
    // inputs

    private void onInput(ViewerInput input) {
        if (disposed || isOwnSelection(input.originPartId())) {
            return; // no echo: a part ignores the selection it made
        }
        latest = input;
        pending = false;
        if (partVisible || loadsWhenHidden(input)) {
            render(input);
        } else {
            dropHiddenContent();
        }
    }

    private void onPending(String originPartId) {
        if (disposed || isOwnSelection(originPartId)) {
            return;
        }
        pending = true;
        if (partVisible) {
            // the selection changed: the shown item is obsolete from now on
            viewers.blank();
            renderedStamp = -1;
            hideSearchRow();
            updateChrome();
        } else {
            dropHiddenContent();
        }
    }

    /**
     * A part that is not the visible tab drops what its viewers hold when a
     * newer input arrives, instead of keeping the superseded item until it is
     * shown again: the legacy controller cleared the viewers that were not
     * showing on every new item ({@code ViewerController.java:266-270,325-330}),
     * and the coordinator releases the items of superseded inputs (their
     * temporary files) shortly after. The part loads the latest input when it
     * becomes visible.
     */
    private void dropHiddenContent() {
        renderedStamp = -1;
        hideSearchRow();
        viewers.clear();
        updateChrome();
    }

    private boolean isOwnSelection(String originPartId) {
        return originPartId != null && part != null && originPartId.equals(part.getElementId());
    }

    /** Hands {@code input} to the multi-viewer unless it already has it. */
    private void render(ViewerInput input) {
        if (input.stamp() == renderedStamp) {
            return;
        }
        renderedStamp = input.stamp();
        // a new load closes the in-viewer search (legacy MultiViewer.loadFile)
        hideSearchRow();
        hitNavigationSuspended = false;
        viewers.load(input);
        updateChrome();
    }

    /**
     * A viewer registered after the part was created (the Office slot of the
     * Preview, once the lookup of LibreOffice ended, task T095): when it takes
     * the type of the latest input, that input is loaded again, so a document
     * selected meanwhile shows. UI thread.
     */
    protected final void viewerAdded(ContentViewer viewer) {
        if (disposed || viewers == null || latest == null || pending || latest.isEmpty()) {
            return;
        }
        String type = contentRole() == SwtMultiViewer.ContentRole.PREVIEW ? latest.viewType() : latest.mediaType();
        if (type == null || !SwtMultiViewer.supports(viewer, type)) {
            return;
        }
        renderedStamp = -1;
        if (partVisible || loadsWhenHidden(latest)) {
            render(latest);
        }
    }

    /** The part became the visible tab: show what the coordinator holds now. */
    private void becameVisible() {
        boolean wasHidden = !partVisible;
        partVisible = true;
        if (wasHidden) {
            // the legacy dock applied the button rule again when shown
            hitNavigationSuspended = false;
        }
        if (pending) {
            viewers.blank();
            renderedStamp = -1;
            updateChrome();
        } else if (latest != null) {
            render(latest);
        }
        if (wasHidden) {
            updateChrome();
        }
    }

    // ------------------------------------------------------------------
    // chrome

    private void createChrome(Composite parent) {
        chrome = new ToolBarManager(SWT.FLAT | SWT.RIGHT);
        ToolBar bar = chrome.createControl(parent);
        bar.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));
        bar.setData(SWTBOT_KEY, widgetId(CHROME));

        // legacy order of the dock actions (App.java:1155-1222)
        if (hasSearchInViewer()) {
            searchAction = action("MenuClass.SearchInViewer", IAction.AS_PUSH_BUTTON, "search", SEARCH, //$NON-NLS-1$ //$NON-NLS-2$
                    this::toggleSearchRow);
            chrome.add(searchAction);
        }
        if (hasCopyImage()) {
            copyAction = action("MenuClass.CopyViewerImage", IAction.AS_PUSH_BUTTON, "copy", COPY, //$NON-NLS-1$ //$NON-NLS-2$
                    this::copyViewerImage);
            chrome.add(copyAction);
        }
        prevAction = action("ViewerController.PrevHit", IAction.AS_PUSH_BUTTON, "prev", PREV_HIT, //$NON-NLS-1$ //$NON-NLS-2$
                () -> navigate(false));
        nextAction = action("ViewerController.NextHit", IAction.AS_PUSH_BUTTON, "next", NEXT_HIT, //$NON-NLS-1$ //$NON-NLS-2$
                () -> navigate(true));
        pinAction = action("ViewerController.FixViewer", IAction.AS_CHECK_BOX, "pin", PIN, //$NON-NLS-1$ //$NON-NLS-2$
                () -> coordinator.setViewerFixed(pinAction.isChecked()));
        toolbarAction = action("ViewerController.ShowToolBar", IAction.AS_CHECK_BOX, "up", TOOLBAR, //$NON-NLS-1$ //$NON-NLS-2$
                this::toggleViewerToolbar);
        chrome.add(prevAction);
        chrome.add(nextAction);
        chrome.add(pinAction);
        chrome.add(toolbarAction);
        chrome.update(true);
        tagChromeItems(bar);
    }

    private Action action(String labelKey, int style, String icon, String idSuffix, Runnable run) {
        Action action = new Action(label(labelKey), style) {
            @Override
            public void run() {
                run.run();
            }
        };
        action.setId(widgetId(idSuffix));
        action.setToolTipText(label(labelKey));
        ImageDescriptor image = icons.descriptor(icon);
        if (image != null) {
            action.setImageDescriptor(image);
        }
        return action;
    }

    /** SWTBot ids on the tool items created by the manager (keyed data survives the plain data the manager sets). */
    private static void tagChromeItems(ToolBar bar) {
        for (ToolItem item : bar.getItems()) {
            if (item.getData() instanceof ActionContributionItem contribution) {
                item.setData(SWTBOT_KEY, contribution.getAction().getId());
            }
        }
    }

    /**
     * Legacy rule of the dock buttons ({@code ViewerController.java:302-331}):
     * previous/next with {@code viewFile != null && ((hasHits &&
     * getHitsSupported() == 0) || getHitsSupported() == 1)}, off after a press
     * of the search button until the next load or until the part is shown again
     * ({@link #hitNavigationSuspended}) and while the search row is open; the
     * toolbar button enabled and selected by the viewer's toolbar support, the
     * search button by the viewer's search support.
     */
    private void updateChrome() {
        if (disposed || chrome == null || viewers == null) {
            return;
        }
        ContentViewer current = viewers.currentViewer();
        ViewerInput shown = current == null ? null : viewers.shownInput();
        HitNavigator hits = current == null ? null : current.hits();
        int support = hits == null ? HitNavigator.SUPPORT_NONE : hits.support();
        boolean hitsEnabled = shown != null && !shown.isEmpty() && !hitNavigationSuspended && !isSearchRowVisible()
                && ((shown.hasHits() && support == HitNavigator.SUPPORT_QUERY_HITS)
                        || support == HitNavigator.SUPPORT_ALWAYS);
        prevAction.setEnabled(hitsEnabled);
        nextAction.setEnabled(hitsEnabled);

        boolean toolbar = current != null && viewers.hasToolbar();
        toolbarAction.setEnabled(toolbar);
        toolbarAction.setChecked(toolbar && viewers.isToolbarVisible());
        updateToolbarIcon();

        if (searchAction != null) {
            searchAction.setEnabled(current != null && current.supportsSearchInViewer());
        }
        if (copyAction != null) {
            copyAction.setEnabled(current != null);
        }
        pinAction.setChecked(coordinator != null && coordinator.isViewerFixed());
    }

    /** Legacy {@code CSelButton}: "up" while the toolbar shows, "down" while it is hidden. */
    private void updateToolbarIcon() {
        ImageDescriptor image = icons.descriptor(toolbarAction.isChecked() ? "up" : "down"); //$NON-NLS-1$ //$NON-NLS-2$
        if (image != null && image != toolbarAction.getImageDescriptor()) {
            toolbarAction.setImageDescriptor(image);
        }
    }

    private void navigate(boolean forward) {
        ContentViewer current = viewers.currentViewer();
        HitNavigator hits = current == null ? null : current.hits();
        if (hits != null) {
            hits.next(forward);
        }
    }

    private void toggleViewerToolbar() {
        viewers.setToolbarVisible(toolbarAction.isChecked());
        updateToolbarIcon();
    }

    /**
     * Whether the part is on the screen now, as the model tells it: a part
     * moved to another stack or put back behind another tab may not have had
     * its visibility event yet (task T153, "Copy viewer image" of the results
     * context menu).
     */
    private boolean isOnScreen() {
        if (partService == null || part == null) {
            return partVisible;
        }
        try {
            return partService.isPartVisible(part);
        } catch (RuntimeException e) {
            return partVisible;
        }
    }

    /** "Copy viewer image": the shown content as an image on the clipboard (legacy {@code copyScreen()}). */
    private void copyViewerImage() {
        ContentViewer current = viewers.currentViewer();
        if (current == null) {
            return;
        }
        ImageData image;
        try {
            image = current.snapshot();
        } catch (RuntimeException e) {
            LOGGER.warn("Viewer {} could not take an image of its content", current.id(), e);
            return;
        }
        if (image == null) {
            LOGGER.debug("Viewer {} has no image to copy", current.id());
            return;
        }
        Clipboard clipboard = new Clipboard(display);
        try {
            clipboard.setContents(new Object[] { image }, new Transfer[] { ImageTransfer.getInstance() });
        } catch (SWTError e) {
            // another process holds the system clipboard (SWT already retried)
            LOGGER.warn("Could not put the viewer image on the clipboard", e);
        } finally {
            clipboard.dispose();
        }
    }

    // ------------------------------------------------------------------
    // in-viewer search ("N/M", legacy SearchPanel of the MultiViewer)

    private void createSearchRow(Composite parent) {
        searchRow = new Composite(parent, SWT.NONE);
        GridLayout layout = new GridLayout(3, false);
        layout.marginHeight = 2;
        searchRow.setLayout(layout);
        GridData rowData = new GridData(SWT.FILL, SWT.TOP, true, false);
        rowData.exclude = true;
        searchRow.setLayoutData(rowData);
        searchRow.setVisible(false);

        searchText = new Text(searchRow, SWT.SEARCH | SWT.ICON_SEARCH | SWT.ICON_CANCEL);
        GridData textData = new GridData(SWT.BEGINNING, SWT.CENTER, false, false);
        textData.widthHint = 240; // legacy SearchPanel width
        searchText.setLayoutData(textData);
        searchText.setData(SWTBOT_KEY, widgetId(SEARCH_TEXT));
        searchText.addModifyListener(event -> searchTermChanged());
        searchText.addListener(SWT.DefaultSelection, event -> {
            if (event.detail == SWT.ICON_CANCEL) {
                hideSearchRow();
            } else {
                searchStep(true);
            }
        });
        searchText.addListener(SWT.Traverse, event -> {
            if (event.detail == SWT.TRAVERSE_ESCAPE) {
                event.doit = false;
                hideSearchRow();
            }
        });

        searchHits = new Label(searchRow, SWT.NONE);
        GridData hitsData = new GridData(SWT.BEGINNING, SWT.CENTER, false, false);
        hitsData.widthHint = 90;
        searchHits.setLayoutData(hitsData);
        searchHits.setData(SWTBOT_KEY, widgetId(SEARCH_HITS));

        ToolBar steps = new ToolBar(searchRow, SWT.FLAT);
        searchStepItem(steps, "prev", "ViewerController.PrevHit", SEARCH_PREV, false); //$NON-NLS-1$ //$NON-NLS-2$
        searchStepItem(steps, "next", "ViewerController.NextHit", SEARCH_NEXT, true); //$NON-NLS-1$ //$NON-NLS-2$
    }

    private void searchStepItem(ToolBar steps, String icon, String labelKey, String idSuffix, boolean forward) {
        ToolItem item = new ToolItem(steps, SWT.PUSH);
        ImageDescriptor descriptor = icons.descriptor(icon);
        if (descriptor != null) {
            item.setImage(descriptor.createImage(display));
            item.addListener(SWT.Dispose, event -> item.getImage().dispose());
        } else {
            item.setText(forward ? ">" : "<"); //$NON-NLS-1$ //$NON-NLS-2$
        }
        item.setToolTipText(label(labelKey));
        item.setData(SWTBOT_KEY, widgetId(idSuffix));
        item.addListener(SWT.Selection, event -> searchStep(forward));
    }

    private boolean isSearchRowVisible() {
        return searchRow != null && searchRow.getVisible();
    }

    private void toggleSearchRow() {
        if (searchRow == null) {
            return;
        }
        // legacy: every press of the search button, opening or closing the
        // search, turns the query hit navigation off until the next load
        hitNavigationSuspended = true;
        if (isSearchRowVisible()) {
            hideSearchRow();
            return;
        }
        ((GridData) searchRow.getLayoutData()).exclude = false;
        searchRow.setVisible(true);
        searchRow.getParent().layout(true, true);
        setSearchHits(-1, -1);
        searchText.setFocus();
        updateChrome();
    }

    private void hideSearchRow() {
        if (!isSearchRowVisible()) {
            return;
        }
        searchRow.setVisible(false);
        ((GridData) searchRow.getLayoutData()).exclude = true;
        if (!searchText.getText().isEmpty()) {
            // an empty term clears the search highlight (legacy SearchPanel.setVisible(false))
            searchText.setText(""); //$NON-NLS-1$
        }
        searchRow.getParent().layout(true, true);
        updateChrome();
    }

    private HitNavigator searchNavigator() {
        ContentViewer current = viewers.currentViewer();
        return current != null && current.supportsSearchInViewer() ? current.hits() : null;
    }

    private void searchTermChanged() {
        long token = ++searchToken;
        HitNavigator navigator = searchNavigator();
        if (navigator == null) {
            setSearchHits(-1, -1);
            return;
        }
        navigator.search(searchText.getText(), (current, total) -> {
            if (token == searchToken) {
                setSearchHits(current, total);
            }
        });
    }

    private void searchStep(boolean forward) {
        long token = searchToken;
        HitNavigator navigator = searchNavigator();
        if (navigator != null) {
            navigator.nextSearchHit(forward, (current, total) -> {
                if (token == searchToken) {
                    setSearchHits(current, total);
                }
            });
        }
    }

    private void setSearchHits(int current, int total) {
        if (searchHits == null || searchHits.isDisposed()) {
            return;
        }
        searchHits.setText(total < 0 ? "" //$NON-NLS-1$
                : LocalizedFormat.format(current) + "/" + LocalizedFormat.format(total)); //$NON-NLS-1$
    }

    // ------------------------------------------------------------------
    // ViewerHost

    @Override
    public Display getDisplay() {
        return display;
    }

    @Override
    public <T> T getService(Class<T> type) {
        return context.get(type);
    }

    @Override
    public void chromeChanged(ContentViewer viewer) {
        if (viewers != null && viewer == viewers.currentViewer()) {
            updateChrome();
        }
    }

    // ------------------------------------------------------------------

    @PreDestroy
    public final void dispose() {
        disposed = true;
        if (stopCopyFromMenu != null) {
            stopCopyFromMenu.run();
        }
        if (partListener != null && partService != null) {
            try {
                partService.removePartListener(partListener);
            } catch (RuntimeException ignore) {
                // service already gone on shutdown
            }
        }
        if (coordinator != null) {
            coordinator.removeListener(coordinatorListener);
        }
        if (viewers != null) {
            viewers.dispose();
        }
        if (chrome != null) {
            chrome.dispose();
        }
    }

    /** SWTBot id of a widget of this part: {@code iped.rcp.viewers.<part>.<suffix>}. */
    public final String widgetId(String suffix) {
        String id = part == null ? getClass().getSimpleName() : part.getElementId();
        String shortName = id.startsWith(PART_ID_PREFIX) ? id.substring(PART_ID_PREFIX.length()) : id;
        return "iped.rcp.viewers." + shortName + '.' + suffix; //$NON-NLS-1$
    }

    /**
     * Legacy label: the desktop catalogs keep the legacy texts escaped for
     * {@code MessageFormat} (e.g. {@code d''écran} in French), because the
     * legacy {@code Messages.getString(key, args...)} formats every lookup.
     */
    static String label(String key) {
        return Messages.getString(key, new Object[0]);
    }

    // ------------------------------------------------------------------
    // probes (SWTBot) — UI thread

    /** The multi-viewer of this part. */
    public final SwtMultiViewer multiViewer() {
        return viewers;
    }

    /** The coordinator of this part's window. */
    public final ViewerLoadCoordinator coordinator() {
        return coordinator;
    }

    // ------------------------------------------------------------------
    // subclass hooks

    /** Registers the viewers in the legacy order: the last compatible one wins. UI thread. */
    protected abstract void registerViewers(SwtMultiViewer multiViewer);

    /** Which content of the input the viewers render. Default: the item itself. */
    protected SwtMultiViewer.ContentRole contentRole() {
        return SwtMultiViewer.ContentRole.ITEM;
    }

    /** Whether the chrome has the in-viewer search (legacy: the preview dock). */
    protected boolean hasSearchInViewer() {
        return false;
    }

    /** Whether the chrome has "copy viewer image" (legacy: the preview dock). */
    protected boolean hasCopyImage() {
        return false;
    }

    /**
     * Whether this part loads {@code input} while it is not the visible tab
     * (legacy: the Text viewer loaded hidden when there were hits, to fill the
     * hits list, {@code ViewerController.java:303}; inventory VW-36).
     */
    protected boolean loadsWhenHidden(ViewerInput input) {
        return false;
    }

    // ------------------------------------------------------------------

    private final class CoordinatorListener implements ViewerLoadCoordinator.Listener {
        @Override
        public void inputChanged(ViewerInput input) {
            onInput(input);
        }

        @Override
        public void inputPending(long stamp, String originPartId) {
            onPending(originPartId);
        }

        @Override
        public void viewerFixedChanged(boolean fixed) {
            if (pinAction != null) {
                pinAction.setChecked(fixed);
            }
        }
    }

    private final class MultiViewerOwner implements SwtMultiViewer.Owner {
        @Override
        public boolean isCurrent(ViewerInput input) {
            return coordinator != null && coordinator.isCurrent(input);
        }

        @Override
        public void loading(ViewerInput input) {
            updateChrome();
        }

        @Override
        public void shown(ViewerInput input, ContentViewer viewer) {
            updateChrome();
            if (coordinator != null && part != null) {
                coordinator.fireRendered(part.getElementId(), input, viewer);
            }
        }
    }

    /**
     * Loads the latest input when this part becomes the visible tab — the
     * legacy "load only the showing viewer" laziness.
     */
    private final class VisibilityListener implements IPartListener {
        @Override
        public void partVisible(MPart p) {
            if (p == part && !disposed) {
                becameVisible();
            }
        }

        @Override
        public void partBroughtToTop(MPart p) {
            if (p == part && !disposed) {
                becameVisible();
            }
        }

        @Override
        public void partActivated(MPart p) {
            // no-op
        }

        @Override
        public void partDeactivated(MPart p) {
            // no-op
        }

        @Override
        public void partHidden(MPart p) {
            if (p == part) {
                partVisible = false;
            }
        }
    }
}
