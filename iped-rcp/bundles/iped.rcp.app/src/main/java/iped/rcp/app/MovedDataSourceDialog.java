package iped.rcp.app;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTException;
import org.eclipse.swt.widgets.DirectoryDialog;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Shell;
import org.osgi.service.component.annotations.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.IMovedDataSourceResolver;
import iped.rcp.core.session.MovedDataSources;

/**
 * The SWT question about a moved data source container (task T125, inventory
 * CI-01, decision DS-11 (b) of the user, 2026-12-08) and about a moved
 * Sleuthkit image, for a file only (task T209, inventory CI-09, decision CI-09
 * (a) of the user, 2026-12-08), registered as the
 * {@link IMovedDataSourceResolver} OSGi service the case session asks while it
 * opens a case: at startup ({@code LifeCycle}), from Open Case and Recent
 * Cases and in the open offered after the New Case wizard ({@code CaseOpener}).
 * It replaces the Swing {@code SelectImagePathWithDialog} of the legacy UI
 * (FR-031).
 *
 * <p>
 * Two steps (divergence DV-110, approved by the user on 2026-12-08: the native
 * choosers do not pick a file and a folder in the same dialog, FR-025): the
 * warning with the legacy text {@code SelectImage.ImageNotFound} and the
 * location, and the buttons File..., Folder... and Cancel (File... and Cancel
 * when only a file goes, the Sleuthkit image of task T209); then the native
 * {@link FileDialog}, which filters on the extension of the missing location as
 * the legacy {@code ImageFilter} does (and offers every file), or the native
 * {@link DirectoryDialog}, both titled with the legacy
 * {@code SelectImage.NewImgPath} and the name of the location, and both opened
 * in the nearest folder of the missing location that exists. Cancelling the
 * chooser goes back to the warning; Cancel (or closing the warning) answers
 * nothing, and the case is refused (divergence DV-109).
 *
 * <p>
 * Threading: the session calls {@link #askNewLocation} from the thread that
 * opens the case, without its lock; the dialogs run on the UI thread through
 * {@link Display#syncExec}, which runs them at once when the caller is the UI
 * thread (a case given at startup, before the workbench window exists: the
 * dialogs then get a hidden parent shell, as the startup error dialog). The
 * nearest existing folder is looked up before, in the calling thread, so no
 * file system probe of a missing drive or share runs on the UI thread at
 * runtime. The native step is a {@link NativeChooser}, which the SWTBot test,
 * unable to drive native dialogs, replaces.
 */
@Component(service = IMovedDataSourceResolver.class)
public class MovedDataSourceDialog implements IMovedDataSourceResolver {

    private static final Logger LOGGER = LoggerFactory.getLogger(MovedDataSourceDialog.class);

    /** Index of the File... button of the warning. */
    private static final int FILE_BUTTON = 0;

    /** Index of the Folder... button of the warning, when a folder goes. */
    private static final int FOLDER_BUTTON = 1;

    /**
     * What the native step shows.
     *
     * @param missing     the location the case recorded, absolute and normalized
     * @param folder      a folder chooser, else a file chooser
     * @param title       the title of the chooser ({@link MovedDataSources#chooserTitle})
     * @param extension   the extension the file chooser filters on, with its dot,
     *                    or {@code null} (no filter, or a folder chooser)
     * @param startFolder the nearest existing folder of {@code missing}, or
     *                    {@code null}
     */
    public record ChooserRequest(Path missing, boolean folder, String title, String extension, String startFolder) {
    }

    /** The native step of the question: a file or a folder chooser. */
    @FunctionalInterface
    public interface NativeChooser {

        /**
         * Shows the chooser on the UI thread.
         *
         * @param parent  the parent shell of the chooser
         * @param request what the chooser shows
         * @return the location chosen, or {@code null} when the user cancelled
         */
        String choose(Shell parent, ChooserRequest request);
    }

    /** The native {@link FileDialog} and {@link DirectoryDialog} of SWT. */
    public static final NativeChooser SYSTEM_CHOOSER = MovedDataSourceDialog::chooseNatively;

    private final NativeChooser chooser;

    /** The service of the application, with the native choosers. */
    public MovedDataSourceDialog() {
        this(SYSTEM_CHOOSER);
    }

    /**
     * @param chooser the native step (the SWTBot test passes one of its own)
     */
    public MovedDataSourceDialog(NativeChooser chooser) {
        this.chooser = Objects.requireNonNull(chooser, "chooser");
    }

    @Override
    public Path askNewLocation(Path missing, Selection selection) {
        Display display = Display.getDefault();
        if (display == null || display.isDisposed()) {
            LOGGER.warn("No display to ask for the new location of the data source {}", missing);
            return null;
        }
        String startFolder = nearestFolder(missing);
        AtomicReference<String> answer = new AtomicReference<>();
        try {
            display.syncExec(() -> answer.set(ask(display, missing, selection, startFolder)));
        } catch (SWTException e) {
            // the display went away (the workbench is closing)
            LOGGER.warn("The question about the data source {} could not be shown: {}", missing, e.toString());
            return null;
        }
        String chosen = answer.get();
        if (chosen == null) {
            LOGGER.info("No new location chosen for the data source {}", missing);
            return null;
        }
        try {
            Path location = Path.of(chosen);
            LOGGER.info("New location chosen for the data source {}: {}", missing, location);
            return location;
        } catch (InvalidPathException e) {
            LOGGER.warn("The location chosen for the data source {} is not a path: {}", missing, chosen);
            return null;
        }
    }

    /** The two steps, on the UI thread; @return the location chosen, or {@code null}. */
    private String ask(Display display, Path missing, Selection selection, String startFolder) {
        Shell visible = visibleShell(display);
        // a case given at startup opens before the workbench window exists
        Shell owner = visible == null ? new Shell(display) : null;
        Shell parent = visible != null ? visible : owner;
        try {
            boolean folderAllowed = selection == Selection.FILE_OR_FOLDER;
            while (true) {
                int choice = warn(parent, missing, folderAllowed);
                boolean folder;
                if (choice == FILE_BUTTON) {
                    folder = false;
                } else if (folderAllowed && choice == FOLDER_BUTTON) {
                    folder = true;
                } else {
                    // Cancel, Escape or the close button of the warning
                    return null;
                }
                ChooserRequest request = new ChooserRequest(missing, folder, MovedDataSources.chooserTitle(missing),
                        folder ? null : MovedDataSources.filterExtension(missing), startFolder);
                String chosen = chooser.choose(parent, request);
                if (chosen != null && !chosen.isBlank()) {
                    return chosen;
                }
                // the chooser was cancelled: back to the warning, whose Cancel refuses the case
            }
        } finally {
            if (owner != null) {
                owner.dispose();
            }
        }
    }

    /**
     * The parent of the dialogs: the active shell (the progress dialog of the
     * open), else the shell of the application shown last, when another
     * application has the focus (the open offered after a long New Case);
     * {@code null} before the workbench window exists.
     */
    private static Shell visibleShell(Display display) {
        Shell active = display.getActiveShell();
        if (active != null && !active.isDisposed()) {
            return active;
        }
        Shell[] shells = display.getShells();
        for (int i = shells.length - 1; i >= 0; i--) {
            if (!shells[i].isDisposed() && shells[i].isVisible()) {
                return shells[i];
            }
        }
        return null;
    }

    /**
     * The warning: the legacy text and the location, with File..., Folder...
     * (when a folder goes) and Cancel. Enter picks the kind the missing
     * location looks like: a name with an extension (the legacy filter) is a
     * file, else a folder.
     *
     * @return the index of the button pressed, or {@link SWT#DEFAULT} when closed
     */
    private static int warn(Shell parent, Path missing, boolean folderAllowed) {
        String file = Messages.getString("OpenCase.movedSource.file");
        String cancel = Messages.getString("Cancel");
        String[] labels = folderAllowed
                ? new String[] { file, Messages.getString("OpenCase.movedSource.folder"), cancel }
                : new String[] { file, cancel };
        int defaultButton = !folderAllowed || MovedDataSources.filterExtension(missing) != null ? FILE_BUTTON
                : FOLDER_BUTTON;
        MessageDialog dialog = new MessageDialog(parent, Messages.getString("OpenCase.movedSource.title"), null,
                MovedDataSources.warningText(missing), MessageDialog.WARNING, defaultButton, labels);
        return dialog.open();
    }

    /** The native choosers of SWT (the default {@link NativeChooser}). */
    private static String chooseNatively(Shell parent, ChooserRequest request) {
        if (request.folder()) {
            DirectoryDialog dialog = new DirectoryDialog(parent, SWT.SHEET);
            dialog.setText(request.title());
            dialog.setMessage(request.title());
            if (request.startFolder() != null) {
                dialog.setFilterPath(request.startFolder());
            }
            return dialog.open();
        }
        FileDialog dialog = new FileDialog(parent, SWT.OPEN | SWT.SHEET);
        dialog.setText(request.title());
        // every file, as the "All Files" filter the legacy JFileChooser keeps
        String every = "win32".equals(SWT.getPlatform()) ? "*.*" : "*";
        if (request.extension() != null) {
            dialog.setFilterExtensions(new String[] { pattern(request.extension()), every });
            dialog.setFilterNames(new String[] { "*" + request.extension(), every });
        } else {
            dialog.setFilterExtensions(new String[] { every });
            dialog.setFilterNames(new String[] { every });
        }
        if (request.startFolder() != null) {
            dialog.setFilterPath(request.startFolder());
        }
        return dialog.open();
    }

    /**
     * The filter pattern of an extension, case insensitive as the legacy
     * filter: the Windows dialog ignores case, the GTK one does not, so it
     * gets the upper-case pattern too.
     */
    private static String pattern(String extension) {
        String lower = "*" + extension;
        if ("win32".equals(SWT.getPlatform())) {
            return lower;
        }
        String upper = "*" + extension.toUpperCase(Locale.ROOT);
        return upper.equals(lower) ? lower : lower + ";" + upper;
    }

    /**
     * The nearest folder of {@code missing} that exists, where the chooser
     * opens; probed in the calling thread (a drive or share that is missing may
     * take long to answer).
     */
    private static String nearestFolder(Path missing) {
        try {
            for (Path folder = missing.toAbsolutePath().normalize().getParent(); folder != null; folder = folder
                    .getParent()) {
                if (Files.isDirectory(folder)) {
                    return folder.toString();
                }
            }
        } catch (RuntimeException e) {
            LOGGER.debug("No existing folder found near {}", missing, e);
        }
        return null;
    }
}
