package iped.rcp.views.bookmarks;

import java.io.File;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.data.Bookmarks;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionClosedException;

/**
 * "Load bookmarks" and "Save bookmarks" of the context menu of the results
 * views (task T153, inventory BM-06): ports of the legacy
 * {@code BookmarksController.askAndLoadState} and {@code askAndSaveState}
 * ({@code MenuClass.java:130-136}, {@code MenuListener.java:354-358}). The
 * file dialog starts in the folder of the case (none in a multicase, whose
 * source has no folder) and remembers the last folder, as the single legacy
 * file chooser does, and lists the bookmark files ({@code *.iped}, the legacy
 * {@code SearchStateFilter}); a saved file without the extension gets it. The
 * file keeps the current format: the engine writes and reads it
 * ({@link BookmarkService#saveBookmarks}, {@link BookmarkService#loadBookmarks}),
 * so a file of either UI loads in the other. The work runs in a job and ends
 * with the legacy messages of success or error.
 */
public final class BookmarkFileActions {

    /**
     * System property naming the bookmark file instead of the file dialog
     * (tests: SWTBot does not drive the dialogs of the system).
     */
    public static final String FILE_PROP = "iped.rcp.bookmarks.file";

    private static final Logger LOGGER = LoggerFactory.getLogger(BookmarkFileActions.class);

    /** The folder of the last file chosen (the legacy file chooser is a singleton). */
    private static volatile String lastFolder;

    private BookmarkFileActions() {
    }

    /** "Load bookmarks": asks for a file and loads it. UI thread. */
    public static void load(Shell shell, BookmarkService bookmarks, ICaseSessionManager sessionManager) {
        CaseSession session = sessionManager.getSession();
        if (session == null) {
            return;
        }
        File file = choose(shell, session, SWT.OPEN);
        if (file == null) {
            return;
        }
        Display display = shell.getDisplay();
        Job job = Job.create(Messages.getString("App.Wait"), (IProgressMonitor monitor) -> {
            try {
                if (sessionManager.getSession() != session) {
                    return Status.CANCEL_STATUS;
                }
                bookmarks.loadBookmarks(file);
                show(display, shell, MessageDialog.INFORMATION, "BookmarksController.LoadSuccess");
            } catch (SessionClosedException e) {
                return Status.CANCEL_STATUS;
            } catch (Exception e) {
                LOGGER.error("Error loading bookmarks from {}", file, e);
                show(display, shell, MessageDialog.ERROR, "BookmarksController.LoadError");
            }
            return Status.OK_STATUS;
        });
        job.schedule();
    }

    /** "Save bookmarks": asks for a file and saves to it. UI thread. */
    public static void save(Shell shell, BookmarkService bookmarks, ICaseSessionManager sessionManager) {
        CaseSession session = sessionManager.getSession();
        if (session == null) {
            return;
        }
        File chosen = choose(shell, session, SWT.SAVE);
        if (chosen == null) {
            return;
        }
        File file = chosen.getName().endsWith(Bookmarks.EXT) ? chosen : new File(chosen.getPath() + Bookmarks.EXT);
        Display display = shell.getDisplay();
        Job job = Job.create(Messages.getString("App.Wait"), (IProgressMonitor monitor) -> {
            try {
                if (sessionManager.getSession() != session) {
                    return Status.CANCEL_STATUS;
                }
                bookmarks.saveBookmarks(file);
                show(display, shell, MessageDialog.INFORMATION, "BookmarksController.SaveSuccess");
            } catch (SessionClosedException e) {
                return Status.CANCEL_STATUS;
            } catch (Exception e) {
                LOGGER.error("Error saving bookmarks to {}", file, e);
                show(display, shell, MessageDialog.ERROR, "BookmarksController.SaveError");
            }
            return Status.OK_STATUS;
        });
        job.schedule();
    }

    /** The file of the action: the test hook, else the file dialog; {@code null} when canceled. */
    private static File choose(Shell shell, CaseSession session, int style) {
        String preset = System.getProperty(FILE_PROP);
        if (preset != null && !preset.isBlank()) {
            return new File(preset.trim());
        }
        FileDialog dialog = new FileDialog(shell, style);
        dialog.setFilterExtensions(new String[] { "*" + Bookmarks.EXT });
        dialog.setFilterNames(new String[] { Messages.getString("SearchStateFilter.BookmarksFile") });
        String folder = lastFolder;
        if (folder == null) {
            File caseDir = session.getSource().getCaseDir();
            folder = caseDir == null ? null : caseDir.getAbsolutePath();
        }
        if (folder != null) {
            dialog.setFilterPath(folder);
        }
        String path = dialog.open();
        if (path == null) {
            return null;
        }
        String parent = dialog.getFilterPath();
        if (parent != null && !parent.isBlank()) {
            lastFolder = parent;
        }
        return new File(path);
    }

    /**
     * A legacy message of the controller (key and {@code key.Title}) over
     * {@code shell}, on the UI thread.
     */
    private static void show(Display display, Shell shell, int kind, String key) {
        if (display.isDisposed()) {
            return;
        }
        display.asyncExec(() -> {
            if (!shell.isDisposed()) {
                MessageDialog.open(kind, shell, Messages.getString(key + ".Title"), Messages.getString(key),
                        SWT.NONE);
            }
        });
    }
}
