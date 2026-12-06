package iped.rcp.views.bookmarks;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.ISchedulingRule;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.rcp.api.ItemId;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionClosedException;
import iped.rcp.views.SearchBarPart;
import iped.rcp.views.common.ProgressPopup;

/**
 * The items a bookmark action of the bookmark manager acts on (task T153,
 * inventory BM-03 and BM-07): the "Dataset" of the legacy manager — the
 * highlighted items or the checked items, plus, optionally, their duplicates
 * by hash ({@code BookmarksManager.java:101-108,137-151}). Like the options of
 * the legacy manager, a singleton, they last for the process and start as the
 * highlighted items without duplicates; the manager shows and sets them, and
 * "Add", "Remove", "New" and the quick bookmark keys of the results views use
 * them ({@code BookmarksManager.java:428-583,679-686}).
 *
 * <p>
 * {@link #apply} is the legacy {@code getUniqueSelectedIds} followed by
 * {@code bookmark}: without items it warns as the legacy does (not for "New"),
 * otherwise a job finds the checked items, adds the duplicates with the legacy
 * progress ({@link ProgressPopup}) and adds the items to the bookmarks,
 * or removes them, with a single save. The jobs run one at a time, in the
 * order of the actions.
 */
public final class BookmarkDataset {

    /** SWTBot id of the shell of the warnings without items. */
    public static final String ALERT_SHELL_ID = BookmarkManagerDialog.ALERT_SHELL_ID;

    private static final Logger LOGGER = LoggerFactory.getLogger(BookmarkDataset.class);

    /** Rule of the bookmark action jobs: one at a time, in the order of the actions. */
    private static final ISchedulingRule RULE = new ISchedulingRule() {
        @Override
        public boolean contains(ISchedulingRule rule) {
            return rule == this;
        }

        @Override
        public boolean isConflicting(ISchedulingRule rule) {
            return rule == this;
        }
    };

    private static volatile boolean checked;
    private static volatile boolean duplicates;

    private BookmarkDataset() {
    }

    /** Whether the actions act on the checked items (else on the highlighted ones). */
    public static boolean isChecked() {
        return checked;
    }

    /** The actions act on the checked items ({@code true}) or on the highlighted ones. */
    public static void setChecked(boolean value) {
        checked = value;
    }

    /** Whether the actions also act on the duplicates (hash) of the items. */
    public static boolean isDuplicates() {
        return duplicates;
    }

    /** The actions also act on the duplicates (hash) of the items, or not. */
    public static void setDuplicates(boolean value) {
        duplicates = value;
    }

    /** Back to the options of a new manager: the highlighted items, no duplicates (tests). */
    public static void reset() {
        checked = false;
        duplicates = false;
    }

    /**
     * Adds the items of the dataset to the bookmarks {@code names}, or removes
     * them. UI thread.
     *
     * @param owner
     *            the shell of the warnings and of the progress of the
     *            duplicates, read on the UI thread when one shows
     * @param highlighted
     *            the highlighted items (the items of the highlighted dataset)
     * @param add
     *            add the items ({@code true}) or remove them
     * @param isNew
     *            the "New" of the manager: without items it does nothing,
     *            without a warning
     * @param done
     *            run on the UI thread when the bookmarks changed, or
     *            {@code null}
     */
    public static void apply(Supplier<Shell> owner, List<ItemId> highlighted, List<String> names, boolean add,
            boolean isNew, BookmarkService bookmarks, ICaseSessionManager sessionManager, Runnable done) {
        boolean useChecked = checked;
        boolean withDuplicates = duplicates;
        Display display = Display.getCurrent();
        if (!useChecked && highlighted.isEmpty()) {
            if (!isNew) {
                warn(owner.get(), "BookmarksManager.AlertNoHighlightedItems");
            }
            return;
        }
        CaseSession session = sessionManager.getSession();
        if (session == null || names.isEmpty()) {
            return;
        }
        List<String> bookmarkNames = List.copyOf(names);
        Job job = Job.create(Messages.getString("App.Wait"), (IProgressMonitor monitor) -> {
            try {
                // the items belong to the session of the action
                if (sessionManager.getSession() != session) {
                    return Status.CANCEL_STATUS;
                }
                List<IItemId> items = useChecked ? bookmarks.getCheckedItems() : engineIds(highlighted);
                if (items.isEmpty()) {
                    if (!isNew) {
                        asyncExec(display, () -> warn(owner.get(), "BookmarksManager.AlertNoCheckedtems"));
                    }
                    return Status.OK_STATUS;
                }
                if (withDuplicates) {
                    addDuplicates(items, bookmarks, display, owner);
                }
                if (sessionManager.getSession() != session) {
                    return Status.CANCEL_STATUS;
                }
                bookmarks.applyToBookmarks(items, bookmarkNames, add);
                if (done != null) {
                    asyncExec(display, done);
                }
                return Status.OK_STATUS;
            } catch (SessionClosedException e) {
                return Status.CANCEL_STATUS;
            } catch (RuntimeException e) {
                if (sessionManager.getSession() != session) {
                    // the session closed under the job
                    return Status.CANCEL_STATUS;
                }
                LOGGER.error("Bookmark action failed: {} items {} {}", add ? "adding" : "removing",
                        add ? "to" : "from", bookmarkNames, e);
                return Status.error(e.getMessage(), e);
            }
        });
        job.setRule(RULE);
        job.schedule();
    }

    /**
     * The duplicates of the items, with the legacy progress: a failure leaves
     * the duplicates found until then and the action goes on, as in the
     * legacy.
     */
    private static void addDuplicates(List<IItemId> items, BookmarkService bookmarks, Display display,
            Supplier<Shell> owner) {
        ProgressPopup progress = new ProgressPopup(display, owner,
                Messages.getString("BookmarksManager.SearchingDuplicates")); //$NON-NLS-1$
        progress.schedule();
        try {
            bookmarks.addDuplicates(items, progress);
        } catch (IOException e) {
            LOGGER.error("Search for duplicates failed; going on with the {} items found", items.size(), e);
        } finally {
            progress.close();
        }
    }

    private static List<IItemId> engineIds(List<ItemId> items) {
        List<IItemId> ids = new ArrayList<>(items.size());
        for (ItemId item : items) {
            ids.add(new iped.engine.data.ItemId(item.sourceId(), item.id()));
        }
        return ids;
    }

    /**
     * A warning of the legacy manager ({@code showMessage}: information,
     * titled as the manager), over {@code shell}. UI thread.
     */
    static void warn(Shell shell, String key) {
        if (shell == null || shell.isDisposed()) {
            return;
        }
        new MessageDialog(shell, Messages.getString("BookmarksManager.Title"), null, Messages.getString(key),
                MessageDialog.INFORMATION, 0, IDialogConstants.OK_LABEL) {
            @Override
            protected void configureShell(Shell newShell) {
                super.configureShell(newShell);
                newShell.setData(SearchBarPart.SWTBOT_KEY, ALERT_SHELL_ID);
            }
        }.open();
    }

    private static void asyncExec(Display display, Runnable runnable) {
        if (display != null && !display.isDisposed()) {
            try {
                display.asyncExec(runnable);
            } catch (RuntimeException e) {
                // the display is being disposed
            }
        }
    }
}
