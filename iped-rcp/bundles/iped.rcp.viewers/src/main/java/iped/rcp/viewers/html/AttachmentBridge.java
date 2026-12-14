package iped.rcp.viewers.html;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.swt.SWTException;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.data.IMultiBookmarks;
import iped.data.SelectionListener;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.viewers.part.RcpAttachmentSearcher;
import iped.rcp.viewers.part.RcpMessageSelector;
import iped.rcp.viewers.web.BrowserShims;
import iped.rcp.viewers.web.BrowserShims.PageBridge;
import iped.rcp.views.common.ExternalOpenUi;

/**
 * The Java side of {@code window.app} and {@code window.msgApp} of the pages of
 * the chats, of the previews with links and of the audio card (task T134,
 * inventory VW-31; task T112, inventory VW-15): the counterpart of the legacy
 * {@code HtmlLinkViewer.AttachmentHandler} and {@code MessageHandler}
 * ({@code HtmlLinkViewer.java:148-158,196-238}) over the
 * {@code BrowserFunction}s of task T128:
 * <ul>
 * <li>{@code app.open(query)} ({@code __ipedOpen}) opens the item of the case
 * the query finds outside ({@link ExternalOpenUi#openLinkedItem}: the
 * confirmation of a dangerous extension under the double-click policy, the
 * file with the extension of its type, the program of the system, or the
 * legacy "attachment not found" message);</li>
 * <li>{@code app.check(query, checked)} ({@code __ipedCheck}) sets the checked
 * state of the items of the query through the {@link BookmarkService}, which
 * saves it and posts {@code bookmarks/CHANGED} (the results table, the gallery
 * and the related items show it), in a Job;</li>
 * <li>{@code app.isChecked(hash)} ({@code __ipedCheckedOf}) answers from the
 * selection cache of the load ({@link RcpAttachmentSearcher#isChecked}); the
 * sync script of the viewer asks for every hash of the page at once (an array
 * in, an array out) and the hashes asked are the hashes "in view" whose
 * boxes follow the changes made elsewhere ({@link #mirror()});</li>
 * <li>{@code app.openExternal()} ({@code __ipedOpenExternal}) opens a copy of
 * the shown page outside;</li>
 * <li>{@code msgApp.selectMessage(id, selected)} ({@code __ipedSelectMsg}) and
 * {@code msgApp.isSelected(id)} ({@code __ipedSelectedOf}, also an array in,
 * an array out) go to the {@link RcpMessageSelector} of task T112.</li>
 * </ul>
 * Every function runs on the UI thread inside the call of the page: it answers
 * from Java state and posts the rest ({@code Display.asyncExec}, Jobs); it
 * never calls {@code evaluate}.
 *
 * <p>
 * {@link #mirror()} is the {@link SelectionListener} of the legacy viewer
 * ({@code HtmlLinkViewer.java:257-281}, registered with the bookmarks of the
 * case as {@code UICaseDataLoader.java:98} did): a change of the checked
 * state of an item whose hash is in view checks or unchecks the boxes named by
 * that hash, and "check all"/"uncheck all" every box of the page; the change a
 * box of the page made itself is not sent back (the legacy {@code checking}
 * flag). Every change also marks the selection cache stale.
 */
public final class AttachmentBridge implements PageBridge {

    private static final Logger LOGGER = LoggerFactory.getLogger(AttachmentBridge.class);

    /**
     * Set by the Job of a check of the page while it writes the checked state
     * (legacy {@code checking}): the mirror skips the change it made.
     */
    private static final ThreadLocal<AttachmentBridge> CHECKING = new ThreadLocal<>();

    /** The hashes of a page asked at once at most (the arguments of GTK are cut, research R15.5). */
    static final int CHUNK = 256;

    /**
     * The sync of a page once loaded (legacy {@code updateSelection},
     * {@code updateMessageSelection} and {@code scrollToPosition} on the
     * {@code SUCCEEDED} state): the first check box of each hash takes the
     * checked state of the hash (the legacy set only the first box it saw of
     * each hash, {@code updatedHashes.add(hash)}), the lines of the selected
     * messages get the class {@code sel} and the navigation of the chat counts
     * them ({@code updateNavigation} of {@code chat.js}), then the element of
     * the scroll target comes into view again, after the page laid itself out.
     * Runs once per document (a reload makes a new one; a fragment navigation
     * of the page does not).
     */
    private static final String SYNC_SCRIPT = "(function () {" //$NON-NLS-1$
            + "if (!window.__ipedConfig || window.__ipedSyncDone) { return; }" //$NON-NLS-1$
            + "window.__ipedSyncDone = true;" //$NON-NLS-1$
            + "var CHUNK = " + CHUNK + ";" //$NON-NLS-1$ //$NON-NLS-2$
            + "function ask(fn, values) {" //$NON-NLS-1$
            + " var answers = [];" //$NON-NLS-1$
            + " if (typeof window[fn] !== 'function') { return answers; }" //$NON-NLS-1$
            + " for (var s = 0; s < values.length; s += CHUNK) {" //$NON-NLS-1$
            + "  var part = values.slice(s, s + CHUNK);" //$NON-NLS-1$
            + "  var got = window[fn](part);" //$NON-NLS-1$
            + "  for (var k = 0; k < part.length; k++) { answers.push(!!(got && got[k])); }" //$NON-NLS-1$
            + " }" //$NON-NLS-1$
            + " return answers;" //$NON-NLS-1$
            + "}" //$NON-NLS-1$
            + "if (window.__ipedConfig.app) {" //$NON-NLS-1$
            + " var boxes = document.getElementsByClassName('check'), first = [], hashes = [], seen = {};" //$NON-NLS-1$
            + " for (var i = 0; i < boxes.length; i++) {" //$NON-NLS-1$
            + "  var hash = boxes[i].getAttribute('name');" //$NON-NLS-1$
            + "  if (hash && !Object.prototype.hasOwnProperty.call(seen, hash)) {" //$NON-NLS-1$
            + "   seen[hash] = true; first.push(boxes[i]); hashes.push(hash);" //$NON-NLS-1$
            + "  }" //$NON-NLS-1$
            + " }" //$NON-NLS-1$
            + " var checked = ask('" + BrowserShims.CHECKED_OF_FUNCTION + "', hashes);" //$NON-NLS-1$ //$NON-NLS-2$
            + " for (var j = 0; j < first.length; j++) { first[j].checked = checked[j] === true; }" //$NON-NLS-1$
            + "}" //$NON-NLS-1$
            + "if (window.__ipedConfig.msgApp) {" //$NON-NLS-1$
            + " var lines = document.getElementsByClassName('line'), withId = [], ids = [];" //$NON-NLS-1$
            + " for (var l = 0; l < lines.length; l++) { if (lines[l].id) { withId.push(lines[l]); ids.push(lines[l].id); } }" //$NON-NLS-1$
            + " var selected = ask('" + BrowserShims.SELECTED_OF_FUNCTION + "', ids);" //$NON-NLS-1$ //$NON-NLS-2$
            + " for (var m = 0; m < withId.length; m++) { if (selected[m] === true) { withId[m].classList.add('sel'); } }" //$NON-NLS-1$
            + " if (typeof window.updateNavigation === 'function') { window.updateNavigation(); }" //$NON-NLS-1$
            + "}" //$NON-NLS-1$
            + "@SCROLL@" //$NON-NLS-1$
            + "})();"; //$NON-NLS-1$

    private final Display display;
    private final Browser browser;
    private final Supplier<RcpAttachmentSearcher> searcher;
    private final RcpMessageSelector selector;
    private final Supplier<BookmarkService> bookmarks;
    private final Supplier<Shell> shell;
    private final Runnable openPage;
    /** The hashes of the check boxes of the shown page (legacy {@code mediaHashesInView}). */
    private final Set<String> hashesInView = ConcurrentHashMap.newKeySet();
    private final Mirror mirror = new Mirror();

    /**
     * @param browser   the browser of the viewer (its display posts the work)
     * @param searcher  the attachment searcher of the open case, or a supplier
     *                  of {@code null}
     * @param selector  the message selector of task T112, or {@code null}
     *                  (the audio card has no {@code msgApp})
     * @param bookmarks the bookmark service, or a supplier of {@code null}
     * @param shell     the shell of the viewer, or a supplier of {@code null}
     *                  once it is disposed
     * @param openPage  opens a copy of the shown page outside (UI thread)
     */
    public AttachmentBridge(Browser browser, Supplier<RcpAttachmentSearcher> searcher, RcpMessageSelector selector,
            Supplier<BookmarkService> bookmarks, Supplier<Shell> shell, Runnable openPage) {
        this.browser = browser;
        this.display = browser.getDisplay();
        this.searcher = searcher;
        this.selector = selector;
        this.bookmarks = bookmarks;
        this.shell = shell;
        this.openPage = openPage;
    }

    /**
     * The sync of the page once loaded ({@link #SYNC_SCRIPT}) with the element
     * the page scrolls to again: of the id {@code scrollId}, else the first of
     * the name {@code scrollName}, else none.
     */
    public static String syncScript(String scrollId, String scrollName) {
        String scroll = ""; //$NON-NLS-1$
        if (scrollId != null) {
            scroll = "if (window.__ipedHL) { window.__ipedHL.scrollToId(" + BrowserShims.json(scrollId) + "); }"; //$NON-NLS-1$ //$NON-NLS-2$
        } else if (scrollName != null) {
            scroll = "if (window.__ipedHL) { window.__ipedHL.scrollToName(" + BrowserShims.json(scrollName) + "); }"; //$NON-NLS-1$ //$NON-NLS-2$
        }
        return SYNC_SCRIPT.replace("@SCROLL@", scroll); //$NON-NLS-1$
    }

    /** A new page is shown: no hash is in view until it asks (legacy {@code RUNNING} state). UI thread. */
    public void pageShown() {
        hashesInView.clear();
    }

    /** The hashes of the check boxes of the shown page. Any thread. */
    public Set<String> hashesInView() {
        return Set.copyOf(hashesInView);
    }

    /**
     * The listener of the checked state of the case that keeps the boxes of
     * the page in step (legacy {@code HtmlLinkViewer} as a
     * {@code SelectionListener}); the owner registers it with the bookmarks of
     * the open case ({@link IMultiBookmarks#addSelectionListener}).
     */
    public SelectionListener mirror() {
        return mirror;
    }

    // ------------------------------------------------------------------
    // window.app

    @Override
    public Object open(Object[] arguments) {
        String query = text(arguments, 0);
        if (query == null) {
            return null;
        }
        post(() -> {
            RcpAttachmentSearcher items = searcher.get();
            Shell parent = shell.get();
            if (items != null && parent != null) {
                ExternalOpenUi.openLinkedItem(parent, query, items::getItem);
            }
        });
        return null;
    }

    @Override
    public Object check(Object[] arguments) {
        String query = text(arguments, 0);
        RcpAttachmentSearcher items = searcher.get();
        BookmarkService service = bookmarks.get();
        if (query == null || items == null || service == null) {
            return null;
        }
        boolean checked = arguments.length > 1 && Boolean.TRUE.equals(arguments[1]);
        Job job = Job.create("Check the attachment of a chat", monitor -> { //$NON-NLS-1$
            // legacy AttachmentSearcherImpl.checkItem: every item of the query
            List<IItemId> ids = items.itemIdsOf(query);
            if (ids.isEmpty()) {
                return Status.OK_STATUS;
            }
            CHECKING.set(this);
            try {
                service.setCheckedEngine(ids, checked);
            } catch (RuntimeException e) {
                // the case is closing: the box keeps what the user clicked
                LOGGER.debug("Attachment of query {} not {}: {}", query, checked ? "checked" : "unchecked", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                        e.toString());
            } finally {
                CHECKING.remove();
            }
            return Status.OK_STATUS;
        });
        job.setSystem(true);
        job.schedule();
        return null;
    }

    @Override
    public Object checkedOf(Object[] arguments) {
        RcpAttachmentSearcher items = searcher.get();
        Object first = arguments.length > 0 ? arguments[0] : null;
        if (first instanceof Object[] values) {
            Object[] answers = new Object[values.length];
            for (int i = 0; i < values.length; i++) {
                answers[i] = isChecked(items, values[i] instanceof String hash ? hash : null);
            }
            return answers;
        }
        return isChecked(items, first instanceof String hash ? hash : null);
    }

    private Boolean isChecked(RcpAttachmentSearcher items, String hash) {
        if (hash == null || hash.isEmpty()) {
            return Boolean.FALSE;
        }
        hashesInView.add(hash);
        return items != null && items.isChecked(hash);
    }

    @Override
    public Object openExternal(Object[] arguments) {
        if (openPage != null) {
            post(openPage);
        }
        return null;
    }

    // ------------------------------------------------------------------
    // window.msgApp (task T112)

    @Override
    public Object selectMessage(Object[] arguments) {
        String id = text(arguments, 0);
        if (selector == null || id == null) {
            return null;
        }
        boolean selected = arguments.length > 1 && Boolean.TRUE.equals(arguments[1]);
        post(() -> selector.selectMessage(id, selected));
        return null;
    }

    @Override
    public Object selectedOf(Object[] arguments) {
        Object first = arguments.length > 0 ? arguments[0] : null;
        if (first instanceof Object[] values) {
            Object[] answers = new Object[values.length];
            for (int i = 0; i < values.length; i++) {
                answers[i] = isSelected(values[i] instanceof String id ? id : null);
            }
            return answers;
        }
        return isSelected(first instanceof String id ? id : null);
    }

    private Boolean isSelected(String id) {
        return selector != null && id != null && selector.isMessageSelected(id);
    }

    // ------------------------------------------------------------------

    /** The text argument at {@code index}, or {@code null}. */
    private static String text(Object[] arguments, int index) {
        if (arguments.length <= index || arguments[index] == null) {
            return null;
        }
        String value = String.valueOf(arguments[index]);
        return value.isEmpty() ? null : value;
    }

    /** Runs {@code work} on the UI thread later, unless the browser went. Any thread. */
    private void post(Runnable work) {
        try {
            display.asyncExec(() -> {
                if (!browser.isDisposed()) {
                    work.run();
                }
            });
        } catch (SWTException e) {
            // the display is gone: nothing to show any more
        }
    }

    /** Runs {@code script} in the shown page later, unless the browser went. Any thread. */
    private void runScript(String script) {
        post(() -> browser.execute(script));
    }

    /** The legacy {@code SelectionListener} of the viewer: the boxes follow the checked state of the case. */
    private final class Mirror implements SelectionListener {

        @Override
        public void setSelected(IItemId item, boolean value) {
            RcpAttachmentSearcher items = searcher.get();
            if (items != null) {
                items.invalidateSelectionCache();
            }
            if (CHECKING.get() == AttachmentBridge.this || hashesInView.isEmpty() || items == null) {
                return;
            }
            String hash = items.getHash(item);
            if (hash == null || !hashesInView.contains(hash)) {
                return;
            }
            runScript("var x = document.getElementsByName(" + BrowserShims.json(hash) + ");" //$NON-NLS-1$ //$NON-NLS-2$
                    + "for (var i = 0; i < x.length; i++) x[i].checked = " + value + ";"); //$NON-NLS-1$ //$NON-NLS-2$
        }

        @Override
        public void clearAll() {
            setAll(false);
        }

        @Override
        public void selectAll() {
            setAll(true);
        }

        private void setAll(boolean value) {
            RcpAttachmentSearcher items = searcher.get();
            if (items != null) {
                items.invalidateSelectionCache();
            }
            runScript("var x = document.getElementsByClassName('check');" //$NON-NLS-1$
                    + "for (var i = 0; i < x.length; i++) x[i].checked = " + value + ";"); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }
}
