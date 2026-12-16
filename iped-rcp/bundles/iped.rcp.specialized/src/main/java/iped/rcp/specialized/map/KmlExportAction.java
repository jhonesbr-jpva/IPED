package iped.rcp.specialized.map;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;

import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.rcp.api.ItemId;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.geo.GeoIndex;
import iped.rcp.core.geo.GeoMarkerBatches;
import iped.rcp.core.geo.KmlExporter;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.session.SessionClosedException;

/**
 * "Export KML" of the toolbar of the map (task T137; inventory MP-11): the
 * legacy {@code KMLResult.saveKML} ({@code KMLResult.java:54-77}). A save
 * dialog of the system with the legacy title ({@code KMLResult.Save}), then,
 * in a Job, the KML of the geo-referenced rows of the active result
 * ({@link KmlExporter}: the same document as the legacy
 * {@code GetResultsKMLWorker}, with the visible columns of the results table
 * without the pseudo-columns, the sort of the result, the rows selected in the
 * table and the checked items), written in UTF-8 (defect D-8 corrected,
 * divergence DV-97). The legacy dialog has no filter and no default name, and
 * neither has this one; a file that exists is replaced after the confirmation
 * of the system dialog.
 *
 * <p>
 * A failure is logged and shown in an error dialog
 * ({@code RcpMap.KmlSaveError}); the legacy printed the exception and wrote
 * nothing (divergence DV-133 (b)).
 *
 * <p>
 * Test hook: {@code -D}{@value #FILE_PROP}{@code =<file>} skips the dialog,
 * which SWTBot cannot drive, and writes that file.
 *
 * <p>
 * UI thread.
 */
public final class KmlExportAction {

    private static final Logger LOGGER = LoggerFactory.getLogger(KmlExportAction.class);

    /** System property naming the file to write without the dialog (SWTBot harness). */
    public static final String FILE_PROP = "iped.rcp.map.kml.file"; //$NON-NLS-1$

    /** Key of the error message in the desktop catalog. */
    static final String ERROR_KEY = "RcpMap.KmlSaveError"; //$NON-NLS-1$

    /** The family of the Job (SWTBot harness). */
    public static final Object FAMILY = new Object();

    private KmlExportAction() {
    }

    /**
     * What the export reads, taken on the UI thread when the action runs.
     *
     * @param result   the active result set, in the order of the table
     * @param index    the geo-referenced items of its source
     * @param columns  the fields of the visible columns of the results table
     * @param selected the items selected in the table
     */
    public record Input(ResultSet result, GeoIndex index, List<String> columns, Set<ItemId> selected) {
    }

    /**
     * Asks for the file and writes the KML of {@code input} in a Job;
     * {@code done} gets the file written (UI thread), for the SWTBot harness.
     * Nothing without a result or an index.
     */
    public static void run(Shell shell, Input input, BookmarkService bookmarks, Consumer<Path> done) {
        if (input == null || input.result() == null || input.index() == null) {
            LOGGER.debug("No KML to export: the map has no result"); //$NON-NLS-1$
            return;
        }
        String target = System.getProperty(FILE_PROP);
        if (target == null || target.isBlank()) {
            FileDialog dialog = new FileDialog(shell, SWT.SAVE);
            dialog.setText(Messages.getString(GeoMarkerBatches.GEO_BUNDLE, "KMLResult.Save")); //$NON-NLS-1$
            dialog.setOverwrite(true);
            target = dialog.open();
            if (target == null) {
                return;
            }
        }
        Path file = Path.of(target);
        Display display = shell.getDisplay();
        Set<ItemId> selected = input.selected() == null ? Set.of() : new HashSet<>(input.selected());
        List<String> columns = KmlExporter.exportedColumns(input.columns());
        ResultSet result = input.result();
        GeoIndex index = input.index();
        Job job = new Job("Export KML") { //$NON-NLS-1$
            @Override
            protected IStatus run(org.eclipse.core.runtime.IProgressMonitor monitor) {
                try {
                    String kml = KmlExporter.kml(index.source(), index, result.result(), columns, result.sortField(),
                            result.sortAscending(), row -> {
                                IItemId item = result.result().getItem(row);
                                return selected.contains(new ItemId(item.getSourceId(), item.getId()));
                            }, item -> bookmarks.isChecked(new ItemId(item.getSourceId(), item.getId())),
                            monitor::isCanceled);
                    KmlExporter.write(file, kml);
                    LOGGER.info("KML of the map saved: {} ({} characters)", file, kml.length()); //$NON-NLS-1$
                    display.asyncExec(() -> {
                        if (done != null) {
                            done.accept(file);
                        }
                    });
                    return Status.OK_STATUS;
                } catch (CancellationException | SessionClosedException e) {
                    LOGGER.debug("KML export canceled: {}", e.getMessage()); //$NON-NLS-1$
                    return Status.CANCEL_STATUS;
                } catch (IOException | RuntimeException e) {
                    LOGGER.error("Could not save the KML of the map to {}", file, e); //$NON-NLS-1$
                    display.asyncExec(() -> {
                        if (!shell.isDisposed()) {
                            MessageDialog.openError(shell, Messages.getString(GeoMarkerBatches.GEO_BUNDLE, "KMLResult.Save"), //$NON-NLS-1$
                                    Messages.getString(ERROR_KEY, file, String.valueOf(e.getMessage())));
                        }
                    });
                    return Status.CANCEL_STATUS;
                }
            }

            @Override
            public boolean belongsTo(Object family) {
                return family == FAMILY;
            }
        };
        job.setUser(true);
        job.schedule();
    }
}
