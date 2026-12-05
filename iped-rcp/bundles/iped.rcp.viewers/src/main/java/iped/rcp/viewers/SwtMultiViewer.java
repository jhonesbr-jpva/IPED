package iped.rcp.viewers;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.apache.tika.mime.MediaType;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.ISchedulingRule;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.action.ToolBarManager;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.StackLayout;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.ToolBar;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.properties.MediaTypes;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;

/**
 * SWT multi-viewer (task T126, inventory VW-09): the counterpart of the legacy
 * {@code iped.viewers.MultiViewer}, one page per registered
 * {@link ContentViewer} in a {@link StackLayout}.
 *
 * <p>
 * Election as in the legacy class ({@code MultiViewer.java:88-96}): viewers are
 * registered in the legacy order and the <b>last</b> one that supports the
 * media type or one of its parent types wins
 * ({@code AbstractViewer.isSupportedType(type, true)},
 * {@code AbstractViewer.java:82-98}). When a viewer becomes current, the others
 * that hold content are cleared ({@code MultiViewer.java:144-148}); a type no
 * viewer supports shows the blank page.
 *
 * <p>
 * Loading ({@link #load}): the election and
 * {@link ContentViewer#prepare} run in a Job, {@link ContentViewer#show} runs on
 * the UI thread only if the input is still the one of the last {@code load}
 * and the {@link Owner} still holds it current. While an input loads, the blank
 * page is shown, so the content of a superseded input never becomes visible —
 * not even in a viewer that changes its control off the UI thread, such as the
 * transitional legacy fallback viewer. The load Jobs of one multi-viewer run
 * one at a time (a scheduling rule, like the lock of the legacy
 * {@code FileProcessor}, {@code FileProcessor.java:117-143}): a newer load
 * cancels the older one and starts when the older {@code prepare} returned, so
 * a viewer never prepares two inputs at once.
 *
 * <p>
 * Each page has a toolbar row with the actions the viewer contributes through
 * {@link ContentViewer#fillToolbar}, hidden when it has none, and shown or
 * hidden by the part chrome ({@link #setToolbarVisible}).
 *
 * <p>
 * All public methods run on the UI thread.
 */
public final class SwtMultiViewer {

    /** Which content of the input the viewers render. */
    public enum ContentRole {
        /** The preview: {@link ViewerInput#stream()} typed by {@link ViewerInput#viewType()}. */
        PREVIEW,
        /** The item itself (Text, Hex, Metadata): {@link ViewerInput#item()} typed by {@link ViewerInput#mediaType()}. */
        ITEM
    }

    /** Callbacks of the part that owns the multi-viewer. UI thread. */
    public interface Owner {

        /** Whether {@code input} is still the one to show (the coordinator's current input). */
        boolean isCurrent(ViewerInput input);

        /** A load of {@code input} started: the blank page is shown meanwhile. */
        default void loading(ViewerInput input) {
            // nothing by default
        }

        /**
         * {@code input} is shown by {@code viewer}, or by nothing (empty input,
         * no viewer for its type, or a load failure) when {@code viewer} is
         * {@code null}.
         */
        void shown(ViewerInput input, ContentViewer viewer);
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(SwtMultiViewer.class);

    private final Composite stack;
    private final StackLayout stackLayout = new StackLayout();
    private final Composite blankPage;
    private final ViewerHost host;
    private final Owner owner;
    private final ContentRole role;
    private final List<Page> pages = new ArrayList<>();
    /** Serializes the load Jobs of this multi-viewer. */
    private final ISchedulingRule loadRule = new LoadRule();

    /** Page showing {@link #shownInput}; {@code null} while blank. */
    private Page currentPage;
    private ViewerInput shownInput;
    /** Stamp of the last {@link #load}; -1 after {@link #blank}. */
    private long loadStamp = -1;
    private Job loadJob;
    private boolean disposed;

    /** Mutual exclusion of the load Jobs of one multi-viewer. */
    private static final class LoadRule implements ISchedulingRule {
        @Override
        public boolean contains(ISchedulingRule rule) {
            return rule == this;
        }

        @Override
        public boolean isConflicting(ISchedulingRule rule) {
            return rule == this;
        }
    }

    private static final class Page {
        final ContentViewer viewer;
        final Composite composite;
        final ToolBarManager toolbar;
        final ToolBar toolbarControl;
        final boolean hasToolbarItems;
        boolean toolbarVisible = true;
        boolean hasContent;

        Page(ContentViewer viewer, Composite composite, ToolBarManager toolbar, ToolBar toolbarControl,
                boolean hasToolbarItems) {
            this.viewer = viewer;
            this.composite = composite;
            this.toolbar = toolbar;
            this.toolbarControl = toolbarControl;
            this.hasToolbarItems = hasToolbarItems;
        }
    }

    /**
     * @param parent parent of the stack (the stack fills it through the
     *               parent's layout)
     * @param host   host handed to the viewers
     * @param owner  callbacks of the owning part
     * @param role   which content of the inputs the viewers render
     */
    public SwtMultiViewer(Composite parent, ViewerHost host, Owner owner, ContentRole role) {
        this.host = host;
        this.owner = owner;
        this.role = role;
        stack = new Composite(parent, SWT.NONE);
        stack.setLayout(stackLayout);
        blankPage = new Composite(stack, SWT.NONE);
        stackLayout.topControl = blankPage;
    }

    /** The stack composite (layout data is the caller's). */
    public Composite getControl() {
        return stack;
    }

    /**
     * Registers a viewer after the ones already registered: a later viewer
     * wins over an earlier one for a type both support. Creates its page,
     * control and toolbar row.
     */
    public void addViewer(ContentViewer viewer) {
        Composite composite = new Composite(stack, SWT.NONE);
        GridLayout layout = new GridLayout(1, false);
        layout.marginWidth = 0;
        layout.marginHeight = 0;
        layout.verticalSpacing = 0;
        composite.setLayout(layout);

        ToolBarManager toolbar = new ToolBarManager(SWT.FLAT | SWT.HORIZONTAL);
        ToolBar toolbarControl = toolbar.createControl(composite);
        GridData toolbarData = new GridData(SWT.FILL, SWT.TOP, true, false);
        toolbarControl.setLayoutData(toolbarData);

        Control control = viewer.createControl(composite, host);
        control.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

        viewer.fillToolbar(toolbar);
        toolbar.update(true);
        boolean hasItems = toolbarControl.getItemCount() > 0;
        toolbarData.exclude = !hasItems;
        toolbarControl.setVisible(hasItems);
        pages.add(new Page(viewer, composite, toolbar, toolbarControl, hasItems));
    }

    /**
     * Loads {@code input}: shows the blank page, elects the viewer and runs its
     * {@link ContentViewer#prepare} in a Job, then shows it if the input is
     * still current. An input without content for this multi-viewer's role
     * clears every viewer right away.
     */
    public void load(ViewerInput input) {
        if (disposed) {
            return;
        }
        cancelLoad();
        loadStamp = input.stamp();
        if (!hasContent(input)) {
            showNothing(input);
            return;
        }
        showBlank();
        owner.loading(input);
        List<Page> candidates = List.copyOf(pages);
        Job job = Job.create("Load the viewer content", //$NON-NLS-1$
                (IProgressMonitor monitor) -> runLoad(input, candidates, monitor));
        job.setSystem(true);
        job.setPriority(Job.INTERACTIVE);
        // one load at a time: a canceled load that is still in its prepare
        // keeps the rule until it returns, and a canceled load that did not
        // start never runs
        job.setRule(loadRule);
        loadJob = job;
        job.schedule();
    }

    /**
     * Stops showing the current input without clearing the viewers: cancels a
     * running load and shows the blank page (a newer input is on its way).
     */
    public void blank() {
        if (disposed) {
            return;
        }
        cancelLoad();
        loadStamp = -1;
        showBlank();
    }

    /** Clears every viewer and shows the blank page. */
    public void clear() {
        if (disposed) {
            return;
        }
        cancelLoad();
        loadStamp = -1;
        clearPages(null);
        showBlank();
        shownInput = null;
    }

    private IStatus runLoad(ViewerInput input, List<Page> candidates, IProgressMonitor monitor) {
        Page page;
        try {
            page = elect(candidates, typeOf(input));
            if (monitor.isCanceled()) {
                return Status.CANCEL_STATUS;
            }
            if (page != null) {
                page.viewer.prepare(input, monitor);
            }
        } catch (OperationCanceledException e) {
            return Status.CANCEL_STATUS;
        } catch (Exception | LinkageError e) {
            if (monitor.isCanceled()) {
                // a superseded load failing while it is abandoned (its item
                // released, the part disposed...) is not a load failure
                LOGGER.debug("Superseded load of '{}' ended with {}", input.name(), e.toString());
                return Status.CANCEL_STATUS;
            }
            LOGGER.warn("Could not load '{}' ({}) in the viewers", input.name(), typeOf(input), e);
            page = null;
        }
        if (monitor.isCanceled()) {
            return Status.CANCEL_STATUS;
        }
        Page shown = page;
        Display display = host.getDisplay();
        if (!display.isDisposed()) {
            display.asyncExec(() -> finish(input, shown));
        }
        return Status.OK_STATUS;
    }

    private void finish(ViewerInput input, Page page) {
        if (disposed || stack.isDisposed() || input.stamp() != loadStamp || !owner.isCurrent(input)) {
            return; // superseded: a newer load or selection owns the stack
        }
        loadJob = null;
        clearPages(page);
        if (page == null) {
            showNothing(input);
            return;
        }
        try {
            page.viewer.show(input);
        } catch (RuntimeException e) {
            LOGGER.warn("Viewer {} could not show '{}'", page.viewer.id(), input.name(), e);
            clearPage(page);
            showNothing(input);
            return;
        }
        page.hasContent = true;
        currentPage = page;
        shownInput = input;
        stackLayout.topControl = page.composite;
        stack.layout(true, true);
        owner.shown(input, page.viewer);
    }

    private void showNothing(ViewerInput input) {
        clearPages(null);
        showBlank();
        shownInput = input;
        owner.shown(input, null);
    }

    private void showBlank() {
        currentPage = null;
        if (!stack.isDisposed() && stackLayout.topControl != blankPage) {
            stackLayout.topControl = blankPage;
            stack.layout(true, true);
        }
    }

    /** Clears every page holding content, except {@code keep}. */
    private void clearPages(Page keep) {
        for (Page page : pages) {
            if (page != keep && page.hasContent) {
                clearPage(page);
            }
        }
    }

    private static void clearPage(Page page) {
        page.hasContent = false;
        try {
            page.viewer.clear();
        } catch (RuntimeException e) {
            LOGGER.warn("Viewer {} could not clear its content", page.viewer.id(), e);
        }
    }

    private void cancelLoad() {
        Job job = loadJob;
        loadJob = null;
        if (job != null) {
            job.cancel();
        }
    }

    private boolean hasContent(ViewerInput input) {
        return role == ContentRole.PREVIEW ? input.stream() != null : input.item() != null;
    }

    private String typeOf(ViewerInput input) {
        return role == ContentRole.PREVIEW ? input.viewType() : input.mediaType();
    }

    /** The last registered viewer supporting {@code type} or one of its parent types; {@code null} for none. */
    private static Page elect(List<Page> candidates, String type) {
        if (type == null) {
            return null;
        }
        Page elected = null;
        for (Page page : candidates) {
            if (supports(page.viewer, type)) {
                elected = page;
            }
        }
        return elected;
    }

    /**
     * Whether {@code viewer} supports {@code type} or one of its parent types
     * (legacy {@code AbstractViewer.isSupportedType(type, true)}: an
     * unparsable type is supported by nobody).
     */
    public static boolean supports(ContentViewer viewer, String type) {
        MediaType mediaType = MediaType.parse(type);
        while (mediaType != null) {
            if (viewer.supports(mediaType.toString())) {
                return true;
            }
            try {
                mediaType = MediaTypes.getParentType(mediaType);
            } catch (RuntimeException e) {
                // no type registry (Tika not initialized): stop at the type itself
                return false;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // state read by the part chrome and the probes

    /** Viewer showing the current input, or {@code null} while blank. */
    public ContentViewer currentViewer() {
        Page page = currentPage;
        return page == null ? null : page.viewer;
    }

    /** Last input whose load completed (possibly with nothing to show), or {@code null}. */
    public ViewerInput shownInput() {
        return shownInput;
    }

    /** Whether the blank page is on top. */
    public boolean isBlank() {
        return currentPage == null;
    }

    /** The registered viewers, in registration order. */
    public List<ContentViewer> viewers() {
        List<ContentViewer> viewers = new ArrayList<>(pages.size());
        for (Page page : pages) {
            viewers.add(page.viewer);
        }
        return Collections.unmodifiableList(viewers);
    }

    /** Whether the current viewer has a toolbar the chrome can show or hide (legacy {@code getToolbarSupported() == 1}). */
    public boolean hasToolbar() {
        Page page = currentPage;
        return page != null && (page.hasToolbarItems || page.viewer.hasToolbar());
    }

    /** Whether the toolbar of the current viewer is visible. */
    public boolean isToolbarVisible() {
        Page page = currentPage;
        if (page == null) {
            return false;
        }
        return page.hasToolbarItems ? page.toolbarVisible : page.viewer.isToolbarVisible();
    }

    /** Shows or hides the toolbar of the current viewer (legacy {@code setToolbarVisible}). */
    public void setToolbarVisible(boolean visible) {
        Page page = currentPage;
        if (page == null) {
            return;
        }
        if (page.hasToolbarItems) {
            page.toolbarVisible = visible;
            ((GridData) page.toolbarControl.getLayoutData()).exclude = !visible;
            page.toolbarControl.setVisible(visible);
            page.composite.layout(true, true);
        }
        page.viewer.setToolbarVisible(visible);
    }

    /** Disposes the viewers. */
    public void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        cancelLoad();
        for (Page page : pages) {
            try {
                page.viewer.dispose();
            } catch (RuntimeException e) {
                LOGGER.warn("Viewer {} failed to dispose", page.viewer.id(), e);
            }
            page.toolbar.dispose();
        }
        currentPage = null;
    }
}
