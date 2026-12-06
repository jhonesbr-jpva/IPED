package iped.rcp.views;

import java.util.ArrayList;
import java.util.List;

import org.apache.lucene.document.Document;
import org.apache.lucene.search.Query;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.ui.di.UISynchronize;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.session.ICaseSessionManager;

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
 */
public final class CheckActions {

    /** Related-set flavor of the check-with-related shortcuts. */
    public enum Related {
        SUBITEMS, PARENT, REFERENCING, REFERENCED_BY
    }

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
     * Ctrl/Alt+R/P/F/D: applies {@code value} to the highlighted rows and to
     * every item related to them per {@code related}.
     */
    public static void checkWithRelated(int[] rows, ResultSet current, Related related, boolean value,
            ICaseSessionManager sessionManager, BookmarkService bookmarks, Runnable repaint, UISynchronize uiSync) {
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
        Job job = Job.create(Messages.getString("App.Wait"), (IProgressMonitor monitor) -> {
            try {
                IPEDMultiSource source = sessionManager.getSession().getSource();
                List<IItemId> all = new ArrayList<>(selected);
                for (IItemId itemId : selected) {
                    Document doc = source.getReader().document(source.getLuceneId(itemId));
                    Query query = switch (related) {
                        case SUBITEMS -> RelatedItemsQueries.subitems(source, doc);
                        case PARENT -> RelatedItemsQueries.parent(source, doc);
                        case REFERENCING -> RelatedItemsQueries.referencing(source, doc);
                        case REFERENCED_BY -> RelatedItemsQueries.referencedBy(source, doc);
                    };
                    if (query == null) {
                        continue;
                    }
                    // same path as the legacy itemSelectionAndResultsByQuery:
                    // plain engine search, no query rewrite
                    IPEDSearcher searcher = new IPEDSearcher(source, query);
                    searcher.setRewritequery(false);
                    MultiSearchResult result = searcher.multiSearch();
                    for (int i = 0; i < result.getLength(); i++) {
                        all.add(result.getItem(i));
                    }
                }
                bookmarks.setCheckedEngine(all, value);
                uiSync.asyncExec(repaint);
                return Status.OK_STATUS;
            } catch (Exception e) {
                LOGGER.error("Check-with-related ({}) failed", related, e);
                return Status.error(e.getMessage(), e);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    private static iped.rcp.api.ItemId toApiId(IItemId itemId) {
        return new iped.rcp.api.ItemId(itemId.getSourceId(), itemId.getId());
    }
}
