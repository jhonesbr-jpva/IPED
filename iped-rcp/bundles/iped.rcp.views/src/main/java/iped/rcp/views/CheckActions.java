package iped.rcp.views;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import org.apache.lucene.document.Document;
import org.apache.lucene.search.Query;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.ISchedulingRule;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionClosedException;
import iped.rcp.views.common.ProgressPopup;

/**
 * Checked-state keyboard actions of the results views (task T046, FR-021) —
 * ports of the legacy {@code ResultTableListener} shortcuts, shared by the
 * results table and, since task T106, the gallery (the legacy gallery passed
 * its keys to the table listeners), on the result rows highlighted in either:
 *
 * <ul>
 * <li>space: toggle the checked state of the highlighted rows (target value =
 * inverse of the FIRST highlighted row, legacy semantics);</li>
 * <li>"check/uncheck highlighted items" of the context menu (task T170,
 * {@link ResultMenu}): set the checked state of the highlighted rows;</li>
 * <li>Ctrl/Alt+R/P/F/D: check/uncheck the highlighted rows AND their
 * subitems / parent / referenced items / referencing items — the related set
 * comes from the exact aux-table queries ({@link RelatedItemsQueries}), like
 * the legacy actions reuse the aux table models.</li>
 * </ul>
 *
 * <p>
 * Bulk writes go through {@link BookmarkService#setCheckedEngine} (single
 * save + single {@code bookmarks/CHANGED}); related-set resolution runs in a
 * Job off the UI thread (Principle V) and the view that acted repaints at
 * the end through its {@code repaint} callback, run on the UI thread (the
 * virtual rows re-read the checked state on {@code SWT.SetData}); the other
 * results views follow the {@code bookmarks/CHANGED} event.
 *
 * <p>
 * The related-set jobs (review of the wave 3 integration) run one at a time,
 * in the order of the actions, as the single-thread executor of the legacy
 * listener runs them, with the legacy progress ({@link ProgressPopup}, note
 * {@code App.Wait}; {@code ResultTableListener.java:281-285,317-367}): its
 * cancel stops before the next highlighted row and keeps the rows done until
 * then with their related items, as the legacy loop does. They belong to the
 * case session of the action: a case closed or replaced while they run
 * cancels them and nothing is written, and the source of each row is the one
 * of the session at that moment, so a near-live reload is followed (item ids
 * do not change across reloads).
 */
public final class CheckActions {

    /** Related-set flavor of the check-with-related shortcuts. */
    public enum Related {
        SUBITEMS, PARENT, REFERENCING, REFERENCED_BY
    }

    /**
     * The related items of one item: the items of the aux-table query of
     * {@code related} for it, searched in {@code source} (the source of the
     * session when the row is read).
     */
    @FunctionalInterface
    interface RelatedItems {
        Iterable<IItemId> of(IPEDMultiSource source, IItemId item, Related related) throws IOException;
    }

    /** The progress of a check with the related items: one step per highlighted row. */
    interface Progress {

        /** Whether the user canceled: the loop stops before the next row. */
        boolean isCanceled();

        /** The loop has {@code max} steps. */
        void setMaximum(long max);

        /** {@code done} steps are done. */
        void setProgress(long done);
    }

    /** No progress and no cancel. */
    static final Progress NO_PROGRESS = new Progress() {
        @Override
        public boolean isCanceled() {
            return false;
        }

        @Override
        public void setMaximum(long max) {
        }

        @Override
        public void setProgress(long done) {
        }
    };

    /**
     * Rule of the check-with-related jobs: one at a time, in the order of the
     * actions (the single-thread executor of the legacy listener).
     */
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

    private static final Logger LOGGER = LoggerFactory.getLogger(CheckActions.class);

    private CheckActions() {
    }

    /**
     * Space: toggle the highlighted rows (legacy first-row semantics). The
     * rows are positions in {@code current}, the result set the view lists;
     * rows out of its range are left out (task T168), so the first row in
     * range decides the new state, and nothing happens without one.
     */
    public static void toggleChecked(int[] rows, ResultSet current, BookmarkService bookmarks, Runnable repaint,
            UISynchronize uiSync) {
        List<IItemId> ids = itemsInRange(rows, current);
        if (ids.isEmpty()) {
            return;
        }
        boolean target = !bookmarks.isChecked(toApiId(ids.get(0)));
        bookmarks.setCheckedEngine(ids, target);
        uiSync.asyncExec(repaint);
    }

    /**
     * "Check highlighted items" and "Uncheck highlighted items" of the context
     * menu of the results views (task T170, legacy {@code MenuClass.java:69-77}
     * → {@code ResultTableListener.itemSelection(value)}): every highlighted row
     * takes {@code value}, whatever its state. Rows out of the range of
     * {@code current}, the result set the view lists, are left out, and nothing
     * happens without a row in range.
     */
    public static void setChecked(int[] rows, ResultSet current, boolean value, BookmarkService bookmarks,
            Runnable repaint, UISynchronize uiSync) {
        List<IItemId> ids = itemsInRange(rows, current);
        if (ids.isEmpty()) {
            return;
        }
        bookmarks.setCheckedEngine(ids, value);
        uiSync.asyncExec(repaint);
    }

    /** The items of the rows in the range of {@code current}, in row order; empty without one. */
    private static List<IItemId> itemsInRange(int[] rows, ResultSet current) {
        if (rows.length == 0 || current == null) {
            return List.of();
        }
        List<IItemId> ids = new ArrayList<>(rows.length);
        for (int row : rows) {
            if (row >= 0 && row < current.size()) {
                ids.add(current.result().getItem(row));
            }
        }
        return ids;
    }

    /**
     * Ctrl/Alt+R/P/F/D and the items of the "advanced check" submenu: applies
     * {@code value} to the highlighted rows and to every item related to them
     * per {@code related}, in a job with the legacy progress over
     * {@code owner} (none without an owner). UI thread.
     *
     * @param owner the shell the progress opens over, asked when it opens, or
     *              {@code null} for no progress
     */
    public static void checkWithRelated(int[] rows, ResultSet current, Related related, boolean value,
            ICaseSessionManager sessionManager, BookmarkService bookmarks, Runnable repaint, UISynchronize uiSync,
            Supplier<Shell> owner) {
        if (rows.length == 0 || current == null) {
            return;
        }
        List<IItemId> selected = new ArrayList<>(rows.length);
        for (int row : rows) {
            if (row >= 0 && row < current.size()) {
                selected.add(current.result().getItem(row));
            }
        }
        if (selected.isEmpty()) {
            return;
        }
        // the rows belong to the session of the action
        CaseSession session = sessionManager.getSession();
        if (session == null) {
            return;
        }
        Display display = Display.getCurrent();
        Job job = Job.create(Messages.getString("App.Wait"), (IProgressMonitor monitor) -> {
            ProgressPopup popup = owner == null || display == null ? null
                    : new ProgressPopup(display, owner, Messages.getString("App.Wait"));
            if (popup != null) {
                popup.schedule();
            }
            try {
                IStatus status = checkWithRelated(session, selected, related, value, sessionManager, bookmarks,
                        CheckActions::relatedItems, popup == null ? NO_PROGRESS : progressOf(popup));
                if (status.isOK()) {
                    uiSync.asyncExec(repaint);
                }
                return status;
            } finally {
                if (popup != null) {
                    popup.close();
                }
            }
        });
        job.setRule(RULE);
        job.setUser(true);
        job.schedule();
    }

    /**
     * The loop of the check with the related items, off the UI thread: for
     * each highlighted item, in order, the item and its related items, read in
     * the source of {@code session} at that row; then one write of them all.
     * A cancel stops before the next row and writes what was gathered until
     * then (the legacy keeps the rows it checked before the cancel). When
     * {@code session} is no longer the open session, before a row, after the
     * last one or when a row fails, nothing is written and the job ends as
     * canceled: the items belong to that case.
     *
     * @return OK when written, CANCEL when nothing was written for a cancel
     *         before the first row or a session that changed, ERROR for a
     *         failure in the open session
     */
    static IStatus checkWithRelated(CaseSession session, List<IItemId> selected, Related related, boolean value,
            ICaseSessionManager sessionManager, BookmarkService bookmarks, RelatedItems relatedItems,
            Progress progress) {
        List<IItemId> all = new ArrayList<>(selected.size());
        try {
            progress.setMaximum(selected.size());
            int done = 0;
            for (IItemId itemId : selected) {
                if (sessionManager.getSession() != session) {
                    return Status.CANCEL_STATUS;
                }
                if (progress.isCanceled()) {
                    break;
                }
                all.add(itemId);
                for (IItemId item : relatedItems.of(session.getSource(), itemId, related)) {
                    all.add(item);
                }
                progress.setProgress(++done);
            }
        } catch (SessionClosedException e) {
            return Status.CANCEL_STATUS;
        } catch (Exception e) {
            if (sessionManager.getSession() != session) {
                // the case was closed or replaced under the job
                return Status.CANCEL_STATUS;
            }
            LOGGER.error("Check-with-related ({}) failed", related, e);
            return Status.error(e.getMessage(), e);
        }
        if (all.isEmpty() || sessionManager.getSession() != session) {
            // canceled before the first row, or the items of another case
            return Status.CANCEL_STATUS;
        }
        bookmarks.setCheckedEngine(all, value);
        return Status.OK_STATUS;
    }

    /**
     * The related items of one item, as the legacy
     * {@code itemSelectionAndResultsByQuery} finds them: the exact aux-table
     * query ({@link RelatedItemsQueries}) and a plain engine search, without
     * query rewrite.
     */
    private static Iterable<IItemId> relatedItems(IPEDMultiSource source, IItemId itemId, Related related)
            throws IOException {
        Document doc = source.getReader().document(source.getLuceneId(itemId));
        Query query = switch (related) {
            case SUBITEMS -> RelatedItemsQueries.subitems(source, doc);
            case PARENT -> RelatedItemsQueries.parent(source, doc);
            case REFERENCING -> RelatedItemsQueries.referencing(source, doc);
            case REFERENCED_BY -> RelatedItemsQueries.referencedBy(source, doc);
        };
        if (query == null) {
            return List.of();
        }
        IPEDSearcher searcher = new IPEDSearcher(source, query);
        searcher.setRewritequery(false);
        MultiSearchResult result = searcher.multiSearch();
        List<IItemId> items = new ArrayList<>(result.getLength());
        for (int i = 0; i < result.getLength(); i++) {
            items.add(result.getItem(i));
        }
        return items;
    }

    /** The legacy progress as the progress of the loop. */
    private static Progress progressOf(ProgressPopup popup) {
        return new Progress() {
            @Override
            public boolean isCanceled() {
                return popup.isCanceled();
            }

            @Override
            public void setMaximum(long max) {
                popup.setMaximum(max);
            }

            @Override
            public void setProgress(long done) {
                popup.setProgress(done);
            }
        };
    }

    private static iped.rcp.api.ItemId toApiId(IItemId itemId) {
        return new iped.rcp.api.ItemId(itemId.getSourceId(), itemId.getId());
    }
}
