package iped.rcp.views.common;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.sql.SQLException;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.program.Program;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.io.IStreamSource;
import iped.parsers.util.Util;
import iped.rcp.api.ItemId;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ExternalOpenPolicy;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionTempFiles;
import iped.rcp.views.SearchBarPart;
import iped.rcp.views.export.ExportActions;
import iped.utils.IOUtil;

/**
 * SWT side of the external opening of an item (task T127, inventory VW-24
 * and VW-37): resolves the item and prepares its file in a job, asks with a
 * {@link MessageDialog} when the {@link ExternalOpenPolicy} says so, and hands
 * the file to the program the operating system associates with it through
 * {@link Program#launch(String)} — the legacy {@code ExternalFileOpen} used
 * {@code java.awt.Desktop}, then {@code rundll32}/{@code xdg-open}. When the
 * launch fails, the item is offered for export, as the legacy UI offered to
 * save it ({@code CopyFiles.saveFile}).
 */
public final class ExternalOpenUi {

    private static final Logger LOGGER = LoggerFactory.getLogger(ExternalOpenUi.class);

    /** SWTBot widget id of the confirmation dialog shell. */
    public static final String CONFIRM_DIALOG_ID = "iped.rcp.views.externalopen.confirm"; //$NON-NLS-1$

    /** SWTBot widget id of the shell of the legacy "attachment not found" message (task T135). */
    public static final String NOT_FOUND_DIALOG_ID = "iped.rcp.views.externalopen.notfound"; //$NON-NLS-1$

    /** Catalog of the legacy texts of the viewers. */
    private static final String VIEWER_BUNDLE = "iped-viewer-messages"; //$NON-NLS-1$

    /** Launches a file with the program associated with it; replaced by the UI tests. */
    private static volatile Predicate<String> launcher = Program::launch;

    private ExternalOpenUi() {
    }

    /**
     * Replaces the launcher (test seam: the UI tests record the files instead
     * of opening programs) and returns the previous one.
     */
    public static Predicate<String> setLauncher(Predicate<String> newLauncher) {
        Predicate<String> previous = launcher;
        launcher = newLauncher == null ? Program::launch : newLauncher;
        return previous;
    }

    /**
     * Opens {@code itemId} externally as a double click does, following the
     * policy of the open case. UI thread; returns at once.
     */
    public static void openItem(Shell shell, ItemId itemId, ICaseSessionManager sessions) {
        if (itemId == null || shell == null || shell.isDisposed()) {
            return;
        }
        Display display = shell.getDisplay();
        Job job = new Job("Open an item externally") { //$NON-NLS-1$
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                try {
                    openInJob(display, shell, itemId, sessions);
                } catch (IOException | RuntimeException e) {
                    LOGGER.warn("Could not open item {} externally", itemId, e); //$NON-NLS-1$
                }
                return Status.OK_STATUS;
            }
        };
        job.setSystem(true);
        job.schedule();
    }

    /**
     * Opens the view file or the preview of {@code itemId} externally ("open
     * view file" of the context menu), without the double-click policy, as the
     * legacy UI did. UI thread; returns at once.
     */
    public static void openViewFile(Shell shell, ItemId itemId, ICaseSessionManager sessions) {
        if (itemId == null || shell == null || shell.isDisposed()) {
            return;
        }
        Display display = shell.getDisplay();
        Job job = new Job("Open a view file externally") { //$NON-NLS-1$
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                try {
                    CaseSession session = sessions.getSession();
                    if (session == null) {
                        return Status.CANCEL_STATUS;
                    }
                    IPEDMultiSource source = session.getSource();
                    IItemId engineId = engineId(itemId);
                    IItem item = source.getItemByItemId(engineId);
                    if (item == null) {
                        return Status.OK_STATUS;
                    }
                    LOGGER.info("Externally opening preview of {}", item.getPath()); //$NON-NLS-1$
                    File file = ExternalOpenPolicy.viewFile(item, engineId, source);
                    if (file != null) {
                        String path = file.getCanonicalPath();
                        asyncOnUi(display, () -> launchOrLog(path));
                    }
                } catch (SQLException | IOException e) {
                    LOGGER.warn("Could not open the view file of {}", itemId, e); //$NON-NLS-1$
                    asyncOnUi(display, () -> {
                        if (!shell.isDisposed()) {
                            MessageDialog.openError(shell, Messages.getString("MenuClass.OpenViewFile"), //$NON-NLS-1$
                                    String.valueOf(e.getMessage()));
                        }
                    });
                } catch (RuntimeException e) {
                    LOGGER.warn("Could not open the view file of {}", itemId, e); //$NON-NLS-1$
                }
                return Status.OK_STATUS;
            }
        };
        job.setSystem(true);
        job.schedule();
    }

    /**
     * Opens shown web content externally, as the link of the page of an HTML
     * document too big to be shown does (task T133, inventory VW-28; legacy
     * {@code HtmlViewer.FileHandler.openExternal}, {@code HtmlViewer.java:182-213}):
     * a temporary copy of {@code content} with the extension {@code .html},
     * the double-click policy decided on the true extension of that copy
     * (legacy {@code IOUtil.isToOpenExternally(fileName, Util.getTrueExtension(tmpFile))}),
     * the confirmation naming {@code fileName} when the policy asks, and the
     * program the operating system associates with the copy. The copy goes to
     * the session folder (the folder of the engine once a case is open, task
     * T156; {@code SessionTempFiles}, task T229) and is deleted when it exits,
     * as the legacy temporary file. UI thread; returns at once.
     */
    public static void openContent(Shell shell, String fileName, IStreamSource content) {
        if (content == null || shell == null || shell.isDisposed()) {
            return;
        }
        Display display = shell.getDisplay();
        Job job = new Job("Open web content externally") { //$NON-NLS-1$
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                try {
                    openContentInJob(display, shell, fileName, content);
                } catch (IOException | RuntimeException e) {
                    LOGGER.warn("Could not open {} externally", fileName, e); //$NON-NLS-1$
                }
                return Status.OK_STATUS;
            }
        };
        job.setSystem(true);
        job.schedule();
    }

    private static void openContentInJob(Display display, Shell shell, String fileName, IStreamSource content)
            throws IOException {
        // the session folder (the one of the engine once a case is open, tasks
        // T156 and T229), not the temporary folder the JVM started with
        File copy = SessionTempFiles.createFile("iped", ".html").toFile(); //$NON-NLS-1$ //$NON-NLS-2$
        copy.deleteOnExit();
        try (InputStream in = content.getSeekableInputStream()) {
            Files.copy(in, copy.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        String name = fileName == null || fileName.isBlank() ? copy.getName() : fileName;
        String extension = Util.getTrueExtension(copy);
        switch (ExternalOpenPolicy.decide(ExternalOpenPolicy.configured(), extension)) {
            case REFUSE:
                return;
            case CONFIRM:
                if (!confirm(display, shell, ExternalOpenPolicy.confirmationMessage(name, extension))) {
                    return;
                }
                break;
            case OPEN:
            default:
                break;
        }
        LOGGER.info("Externally opening a copy of {}", name); //$NON-NLS-1$
        String path = copy.getCanonicalPath();
        asyncOnUi(display, () -> launchOrLog(path));
    }

    /**
     * Opens an attachment of a shown e-mail or Outlook message externally, as
     * the legacy viewers opened it by its index in the page (task T135,
     * inventory VW-33; {@code EmailViewer.internalAttachOpen},
     * {@code EmailViewer.java:169-176}, and {@code MsgViewer.AttachmentOpen.open},
     * {@code MsgViewer.java:589-602}): a temporary copy of {@code content} named
     * with the extension of {@code attachName}, renamed to its true extension
     * ({@code Util.getTrueExtension}, {@code Util.getFileRenamedToExt}), the
     * double-click policy decided on that extension with the confirmation
     * naming the attachment (legacy {@code IOUtil.isToOpenExternally(name, ext)}),
     * and the program the operating system associates with the copy. The copy
     * goes to the session folder (the folder of the engine once a case is
     * open, task T156; {@code SessionTempFiles}, task T229) and is deleted when
     * it exits. UI thread; returns at once.
     */
    public static void openAttachment(Shell shell, String attachName, IStreamSource content) {
        if (content == null || shell == null || shell.isDisposed()) {
            return;
        }
        Display display = shell.getDisplay();
        Job job = new Job("Open an attachment externally") { //$NON-NLS-1$
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                try {
                    openAttachmentInJob(display, shell, attachName, content);
                } catch (IOException | RuntimeException e) {
                    LOGGER.warn("Could not open attachment {} externally", attachName, e); //$NON-NLS-1$
                }
                return Status.OK_STATUS;
            }
        };
        job.setSystem(true);
        job.schedule();
    }

    private static void openAttachmentInJob(Display display, Shell shell, String attachName, IStreamSource content)
            throws IOException {
        String fileExt = ""; //$NON-NLS-1$
        if (attachName != null && attachName.lastIndexOf('.') > -1) {
            fileExt = IOUtil.getValidFilename(attachName.substring(attachName.lastIndexOf('.')));
        }
        File copy = SessionTempFiles.createFile("attach", fileExt).toFile(); //$NON-NLS-1$
        copy.deleteOnExit();
        try (InputStream in = content.getSeekableInputStream()) {
            Files.copy(in, copy.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        String extension = Util.getTrueExtension(copy);
        File renamed = Util.getFileRenamedToExt(copy, extension);
        renamed.deleteOnExit();
        String name = attachName == null ? renamed.getName() : attachName;
        switch (ExternalOpenPolicy.decide(ExternalOpenPolicy.configured(), extension)) {
            case REFUSE:
                return;
            case CONFIRM:
                if (!confirm(display, shell, ExternalOpenPolicy.confirmationMessage(name, extension))) {
                    return;
                }
                break;
            case OPEN:
            default:
                break;
        }
        LOGGER.info("Externally opening attachment {}", name); //$NON-NLS-1$
        String path = renamed.getCanonicalPath();
        asyncOnUi(display, () -> launchOrLog(path));
    }

    /**
     * Opens externally the item of the case a link of a shown page points to
     * by a query — the partial attachment of an {@code .emlx} found in the case
     * (task T135, inventory VW-33; legacy {@code HtmlLinkViewer.AttachmentHandler.open},
     * {@code HtmlLinkViewer.java:198-226}): the first item of
     * {@code luceneQuery} ({@code finder}, which reads the index), the
     * double-click policy decided on its type with the confirmation naming it,
     * the file of the item with the extension of its type
     * ({@link ExternalOpenPolicy#prepareFile}, as the legacy
     * {@code Util.getFileWithRightExt}) and the program the operating system
     * associates with it; the legacy message {@code HtmlLinkViewer.AttachNotFound}
     * when there is no file (the legacy viewer failed on an item it did not
     * find; here it gets the same message). UI thread; returns at once.
     */
    public static void openLinkedItem(Shell shell, String luceneQuery, Function<String, IItem> finder) {
        if (luceneQuery == null || finder == null || shell == null || shell.isDisposed()) {
            return;
        }
        Display display = shell.getDisplay();
        Job job = new Job("Open a linked item externally") { //$NON-NLS-1$
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                try {
                    openLinkedItemInJob(display, shell, luceneQuery, finder);
                } catch (RuntimeException e) {
                    LOGGER.warn("Could not open the item of query {} externally", luceneQuery, e); //$NON-NLS-1$
                }
                return Status.OK_STATUS;
            }
        };
        job.setSystem(true);
        job.schedule();
    }

    private static void openLinkedItemInJob(Display display, Shell shell, String luceneQuery,
            Function<String, IItem> finder) {
        IItem item = finder.apply(luceneQuery);
        File file = null;
        if (item != null) {
            String type = item.getType() == null ? "" : item.getType(); //$NON-NLS-1$
            switch (ExternalOpenPolicy.decide(ExternalOpenPolicy.configured(), type)) {
                case REFUSE:
                    return;
                case CONFIRM:
                    if (!confirm(display, shell, ExternalOpenPolicy.confirmationMessage(item.getName(), type))) {
                        return;
                    }
                    break;
                case OPEN:
                default:
                    break;
            }
            try {
                file = ExternalOpenPolicy.prepareFile(item);
            } catch (IOException e) {
                LOGGER.warn("Could not prepare the file of the item of query {}", luceneQuery, e); //$NON-NLS-1$
            }
        }
        if (file == null) {
            LOGGER.info("Attachment not found by query {}", luceneQuery); //$NON-NLS-1$
            asyncOnUi(display, () -> {
                if (!shell.isDisposed()) {
                    MessageDialog dialog = new MessageDialog(shell, "", null, //$NON-NLS-1$
                            Messages.getString(VIEWER_BUNDLE, "HtmlLinkViewer.AttachNotFound"), //$NON-NLS-1$
                            MessageDialog.INFORMATION, 0, IDialogConstants.OK_LABEL) {
                        @Override
                        protected void configureShell(Shell newShell) {
                            super.configureShell(newShell);
                            newShell.setData(SearchBarPart.SWTBOT_KEY, NOT_FOUND_DIALOG_ID);
                        }
                    };
                    dialog.open();
                }
            });
            return;
        }
        LOGGER.info("Externally opening file {}", item.getPath()); //$NON-NLS-1$
        String path;
        try {
            path = file.getCanonicalPath();
        } catch (IOException e) {
            path = file.getAbsolutePath();
        }
        String launched = path;
        asyncOnUi(display, () -> launchOrLog(launched));
    }

    /**
     * Whether "open view file" applies to {@code itemId}: the item has a view
     * file or a preview. Reads one stored document of the index.
     */
    public static boolean hasViewFile(ItemId itemId, ICaseSessionManager sessions) {
        CaseSession session = itemId == null ? null : sessions.getSession();
        if (session == null) {
            return false;
        }
        try {
            return ExternalOpenPolicy.hasViewFile(session.getSource().getItemByItemId(engineId(itemId)));
        } catch (RuntimeException e) {
            LOGGER.debug("Could not read item {}: {}", itemId, e.toString()); //$NON-NLS-1$
            return false;
        }
    }

    private static void openInJob(Display display, Shell shell, ItemId itemId, ICaseSessionManager sessions)
            throws IOException {
        CaseSession session = sessions.getSession();
        if (session == null) {
            return;
        }
        IPEDMultiSource source = session.getSource();
        IItem item = source.getItemByItemId(engineId(itemId));
        IItem target = item == null ? null : ExternalOpenPolicy.openTarget(item, source);
        if (target == null) {
            return;
        }
        String type = target.getType() == null ? "" : target.getType(); //$NON-NLS-1$
        switch (ExternalOpenPolicy.decide(ExternalOpenPolicy.configured(), type)) {
            case REFUSE:
                return;
            case CONFIRM:
                if (!confirm(display, shell, ExternalOpenPolicy.confirmationMessage(target.getName(), type))) {
                    return;
                }
                break;
            case OPEN:
            default:
                break;
        }
        LOGGER.info("Externally opening file {}", target.getPath()); //$NON-NLS-1$
        File file = ExternalOpenPolicy.prepareFile(target);
        String path = file.getCanonicalPath();
        asyncOnUi(display, () -> {
            if (!launchOrLog(path) && !shell.isDisposed()) {
                // the legacy UI offered to save the item instead
                ExportActions.exportSelectedItems(shell, List.of(itemId), sessions);
            }
        });
    }

    /** The legacy Yes/No warning question, asked on the UI thread. */
    private static boolean confirm(Display display, Shell shell, String message) {
        boolean[] answer = new boolean[1];
        if (display.isDisposed()) {
            return false;
        }
        display.syncExec(() -> {
            if (shell.isDisposed()) {
                return;
            }
            MessageDialog dialog = new MessageDialog(shell, "", null, message, MessageDialog.WARNING, 0, //$NON-NLS-1$
                    IDialogConstants.YES_LABEL, IDialogConstants.NO_LABEL) {
                @Override
                protected void configureShell(Shell newShell) {
                    super.configureShell(newShell);
                    newShell.setData(SearchBarPart.SWTBOT_KEY, CONFIRM_DIALOG_ID);
                }
            };
            answer[0] = dialog.open() == 0;
        });
        return answer[0];
    }

    private static boolean launchOrLog(String path) {
        boolean launched = false;
        try {
            launched = launcher.test(path);
        } catch (RuntimeException e) {
            LOGGER.warn("Launching {} failed", path, e); //$NON-NLS-1$
        }
        if (!launched) {
            LOGGER.warn("No program opened {}", path); //$NON-NLS-1$
        }
        return launched;
    }

    private static void asyncOnUi(Display display, Runnable runnable) {
        if (!display.isDisposed()) {
            display.asyncExec(runnable);
        }
    }

    private static IItemId engineId(ItemId itemId) {
        return new iped.engine.data.ItemId(itemId.sourceId(), itemId.id());
    }
}
