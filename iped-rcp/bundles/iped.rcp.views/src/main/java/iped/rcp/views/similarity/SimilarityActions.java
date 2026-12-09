package iped.rcp.views.similarity;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.apache.lucene.search.Query;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.jface.dialogs.InputDialog;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.SimilarFacesSearch;
import iped.rcp.api.ItemId;
import iped.rcp.core.filters.ExternalReferences;
import iped.rcp.core.filters.ExternalReferences.FaceEncoder;
import iped.rcp.core.filters.ExternalReferences.FaceRecognitionUnavailableException;
import iped.rcp.core.filters.ExternalReferences.NoFaceFoundException;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.filters.PythonFaceEncoder;
import iped.rcp.core.filters.ReferenceFaces;
import iped.rcp.core.filters.SimilarityFilters;
import iped.rcp.core.filters.SimilarityFilters.FaceOptions;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionClosedException;
import iped.rcp.views.SearchJobs;

/**
 * Similarity search actions of the results-table context menu (task T032,
 * FR-013/SI-01..03): wire the engine similarity searches into the
 * {@link FilterStateService} slots, mirroring the legacy
 * {@code SimilarImagesFilterActions}/{@code SimilarFacesFilterActions}/
 * {@code MenuListener.similarDocs} flows, for the highlighted item and (task
 * T107) for an image file outside the case: "External image..." and
 * "External face...".
 *
 * <p>
 * A search belongs to the case session open when it starts (task T156): it
 * sets its filter only while that session is still the open one, takes it out
 * again when the session was closed or replaced while it set it, and ends
 * canceled, not failed, when the case is closed or switched during the search
 * (a {@link SessionClosedException} of the search service, or a failure once
 * its session is gone, as the read of a closed source). The case opened since
 * never gets a filter bound to the source of the case that is gone.
 *
 * <p>
 * The similar images and faces searches list their results through
 * {@link SearchService#refreshByScore} (task T173, inventory SI-04): sorted by
 * score, best first, unless already sorted by score, and clearing the filter
 * gives back the sort of before the search while the table is still sorted
 * by score, as the legacy actions do.
 *
 * <p>
 * Both similar faces searches ask their options first (task T174, inventory
 * SI-05): once the faces of the reference are known, the
 * {@link SimilarFacesOptionsDialog} shows them with the minimum score and the
 * mode, and the search runs with the options chosen
 * ({@link SimilarityFilters#setSimilarFaces(FilterStateService, IPEDMultiSource, IItem, FaceOptions)});
 * Cancel searches nothing and leaves the filters as they were.
 *
 * <p>
 * The control of an active similar images or faces filter in the filters
 * panel shows the reference of the search, which the filter keeps with its id
 * in the case or none for an external file, and its click takes out only that
 * filter ({@link #clearSimilarity}, task T199, inventory SI-06).
 *
 * <p>
 * Test hooks: {@code -Diped.rcp.similarity.external.file} bypasses the native
 * file dialog of the external searches (native dialogs cannot be driven by
 * SWTBot - T014), and
 * {@link #searchSimilarFacesExternal(Shell, Path, FaceEncoder, ICaseSessionManager, FilterStateService, SearchService, UISynchronize)}
 * takes the face recognition to run.
 */
public final class SimilarityActions {

    private static final Logger LOGGER = LoggerFactory.getLogger(SimilarityActions.class);

    /** Test hook honored instead of the native file dialog of the external searches. */
    public static final String EXTERNAL_FILE_PROP = "iped.rcp.similarity.external.file";

    private static final int DEFAULT_DOC_SIMILARITY_PERCENT = 70; // legacy MenuListener default

    private SimilarityActions() {
    }

    /**
     * Similar images from the highlighted item (legacy "Current item"): no-op
     * when the item has no similarity features, then the results by score
     * ({@link SearchService#refreshByScore}) — both legacy
     * {@code SimilarImagesFilterActions} behaviors.
     */
    public static void searchSimilarImages(Shell shell, ItemId reference, ICaseSessionManager sessionManager,
            FilterStateService filterState, SearchService searchService, UISynchronize uiSync) {
        runWithItem(shell, reference, sessionManager, uiSync, (session, source, item, monitor) -> {
            if (!SimilarityFilters.setSimilarImages(filterState, source, item, engineId(reference))) {
                LOGGER.info("Item {} has no image similarity features, filter not applied", item.getName());
                return Status.OK_STATUS;
            }
            if (!keptFor(session, sessionManager, filterState, FilterStateService.SIMILAR_IMAGES)) {
                return Status.CANCEL_STATUS;
            }
            searchService.refreshByScore(session, FilterStateService.SIMILAR_IMAGES);
            return Status.OK_STATUS;
        });
    }

    /**
     * Similar images from an image file outside the case (legacy "External
     * image...", {@code SimilarImagesFilterActions.searchSimilarImages(true)}):
     * asks for the file, then {@link #searchSimilarImagesExternal(Shell, Path,
     * ICaseSessionManager, FilterStateService, SearchService, UISynchronize)}.
     * UI thread.
     */
    public static void searchSimilarImagesExternal(Shell shell, ICaseSessionManager sessionManager,
            FilterStateService filterState, SearchService searchService, UISynchronize uiSync) {
        Path file = chooseImage(shell, "ImageSimilarity.ExternalTitle", "ImageSimilarity.Image");
        if (file != null) {
            searchSimilarImagesExternal(shell, file, sessionManager, filterState, searchService, uiSync);
        }
    }

    /**
     * Similar images from the image {@code file}, in a Job: the reference
     * features of the legacy external search
     * ({@link ExternalReferences#similarImage}), the same filters as for an
     * item of the case and the results by score
     * ({@link SearchService#refreshByScore}); the legacy error dialog when the
     * file is not an image that can be read.
     */
    public static void searchSimilarImagesExternal(Shell shell, Path file, ICaseSessionManager sessionManager,
            FilterStateService filterState, SearchService searchService, UISynchronize uiSync) {
        runWithSource(Messages.getString("SearchBar.Searching"), sessionManager, (session, monitor) -> {
            IItem reference = ExternalReferences.similarImage(file);
            if (monitor.isCanceled() || !isOpen(sessionManager, session)) {
                return Status.CANCEL_STATUS;
            }
            if (reference == null) {
                LOGGER.info("External similar image {} could not be read", file);
                showMessage(shell, uiSync, MessageDialog.ERROR, legacy("ImageSimilarity.ExternalTitle"),
                        legacy("ImageSimilarity.ExternalError"));
                return Status.OK_STATUS;
            }
            SimilarityFilters.setSimilarImages(filterState, session.getSource(), reference);
            if (!keptFor(session, sessionManager, filterState, FilterStateService.SIMILAR_IMAGES)) {
                return Status.CANCEL_STATUS;
            }
            searchService.refreshByScore(session, FilterStateService.SIMILAR_IMAGES);
            return Status.OK_STATUS;
        });
    }

    /**
     * Similar faces from the highlighted item (legacy "Current item"): no-op
     * when the item has no face encodings, then the options dialog and the
     * results by score ({@link #searchFacesOf}), as the legacy
     * {@code SimilarFacesFilterActions} does for both of its sources.
     */
    public static void searchSimilarFaces(Shell shell, ItemId reference, ICaseSessionManager sessionManager,
            FilterStateService filterState, SearchService searchService, UISynchronize uiSync) {
        runWithItem(shell, reference, sessionManager, uiSync, (session, source, item, monitor) -> {
            if (item.getExtraAttribute(SimilarFacesSearch.FACE_FEATURES) == null) {
                LOGGER.info("Item {} has no face features, filter not applied", item.getName());
                return Status.OK_STATUS;
            }
            return searchFacesOf(shell, session, item, engineId(reference), monitor, sessionManager, filterState,
                    searchService, uiSync);
        });
    }

    /**
     * Similar faces from an image file outside the case (legacy "External
     * face...", {@code SimilarFacesFilterActions.searchSimilarFaces(true)}):
     * asks for the file, then {@link #searchSimilarFacesExternal(Shell, Path,
     * ICaseSessionManager, FilterStateService, SearchService, UISynchronize)}.
     * UI thread.
     */
    public static void searchSimilarFacesExternal(Shell shell, ICaseSessionManager sessionManager,
            FilterStateService filterState, SearchService searchService, UISynchronize uiSync) {
        Path file = chooseImage(shell, "FaceSimilarity.ExternalTitle", "FaceSimilarity.Image");
        if (file != null) {
            searchSimilarFacesExternal(shell, file, sessionManager, filterState, searchService, uiSync);
        }
    }

    /**
     * Similar faces from the image {@code file}, in a Job named as the legacy
     * wait dialog ("Loading Face..."): the face recognition of IPED over the
     * file ({@link ExternalReferences#similarFaces} with the
     * {@link PythonFaceEncoder} of the case), then the options dialog, the
     * same filter as for an item of the case — whose faces the image viewer
     * then highlights in the shown item (VW-12) — and the results by score
     * ({@link #searchFacesOf}). When the face recognition cannot run in this
     * installation (no Python, no JEP, missing modules) a warning says so
     * instead of searching (task T107); no face found and an unreadable file
     * are the legacy errors.
     */
    public static void searchSimilarFacesExternal(Shell shell, Path file, ICaseSessionManager sessionManager,
            FilterStateService filterState, SearchService searchService, UISynchronize uiSync) {
        searchExternalFaces(shell, file, session -> new PythonFaceEncoder(moduleDir(session.getSource())),
                sessionManager, filterState, searchService, uiSync);
    }

    /**
     * {@link #searchSimilarFacesExternal(Shell, Path, ICaseSessionManager, FilterStateService, SearchService, UISynchronize)}
     * with the face recognition {@code encoder} in place of the one of the
     * case: the test hook of the options dialog (task T174), whose tests
     * give the faces of a picture without the Python of IPED.
     */
    public static void searchSimilarFacesExternal(Shell shell, Path file, FaceEncoder encoder,
            ICaseSessionManager sessionManager, FilterStateService filterState, SearchService searchService,
            UISynchronize uiSync) {
        searchExternalFaces(shell, file, session -> encoder, sessionManager, filterState, searchService, uiSync);
    }

    /** The external face search with the face recognition {@code encoder} gives for the session of the search. */
    private static void searchExternalFaces(Shell shell, Path file, Function<CaseSession, FaceEncoder> encoder,
            ICaseSessionManager sessionManager, FilterStateService filterState, SearchService searchService,
            UISynchronize uiSync) {
        String title = legacy("FaceSimilarity.ExternalTitle");
        runWithSource(legacy("FaceSimilarity.LoadingFace"), sessionManager, (session, monitor) -> {
            IItem reference;
            try {
                // closing the case cancels the recognition, as the cancel button does
                reference = ExternalReferences.similarFaces(file, encoder.apply(session),
                        () -> monitor.isCanceled() || !isOpen(sessionManager, session));
            } catch (CancellationException e) {
                return Status.CANCEL_STATUS;
            } catch (FaceRecognitionUnavailableException e) {
                LOGGER.warn("External face search unavailable ({}): {}", e.reason(), e.getMessage(), e);
                showMessage(shell, uiSync, MessageDialog.WARNING, title, e.userMessage());
                return Status.OK_STATUS;
            } catch (NoFaceFoundException e) {
                LOGGER.info("External face search: {}", e.getMessage());
                showMessage(shell, uiSync, MessageDialog.ERROR, title, e.userMessage());
                return Status.OK_STATUS;
            } catch (IOException e) {
                LOGGER.warn("External face image {} could not be read", file, e);
                showMessage(shell, uiSync, MessageDialog.ERROR, title, legacy("ImageSimilarity.ExternalError"));
                return Status.OK_STATUS;
            } catch (Exception e) {
                if (!isOpen(sessionManager, session)) {
                    // most likely the close of the case read during the recognition
                    LOGGER.debug("External face search canceled: the case session was closed or replaced", e);
                    return Status.CANCEL_STATUS;
                }
                // legacy: the message of the failure in an error dialog
                LOGGER.error("External face search failed for {}", file, e);
                showMessage(shell, uiSync, MessageDialog.ERROR, title,
                        e.getMessage() != null ? e.getMessage() : e.toString());
                return Status.OK_STATUS;
            }
            if (monitor.isCanceled() || !isOpen(sessionManager, session)) {
                return Status.CANCEL_STATUS;
            }
            return searchFacesOf(shell, session, reference, null, monitor, sessionManager, filterState,
                    searchService, uiSync);
        });
    }

    /**
     * The similar faces search of {@code reference} — an item of the case or
     * an external face — once its faces are known, in the Job of the search
     * (task T174, inventory SI-05; legacy
     * {@code SimilarFacesFilterActions.java:169-197}): the image and the faces
     * of the reference ({@link ReferenceFaces}), the options dialog over them
     * with the score and the mode of the last search, then, on OK, the filter
     * with the chosen options and the results by score
     * ({@link SearchService#refreshByScore}). Cancel searches nothing: the
     * filters and the options stay as they were. The options are asked only
     * while the session of the search is the open one, and the filter is set
     * only while it still is (task T156).
     *
     * @param referenceId the id of {@code reference} in the case, by which the
     *                    filter rebuilt over the source of a near-live reload
     *                    finds it again (task T196), or {@code null} for an
     *                    external face
     */
    private static IStatus searchFacesOf(Shell shell, CaseSession session, IItem reference, IItemId referenceId,
            IProgressMonitor monitor, ICaseSessionManager sessionManager, FilterStateService filterState,
            SearchService searchService, UISynchronize uiSync) {
        ReferenceFaces faces = ReferenceFaces.of(reference);
        if (monitor.isCanceled() || !isOpen(sessionManager, session)) {
            return Status.CANCEL_STATUS;
        }
        FaceOptions options = chooseFaceOptions(shell, faces, sessionManager, session, uiSync);
        if (options == null) {
            LOGGER.debug("Similar faces search of {} canceled in its options dialog", reference.getName());
            return Status.CANCEL_STATUS;
        }
        if (monitor.isCanceled() || !isOpen(sessionManager, session)) {
            return Status.CANCEL_STATUS;
        }
        SimilarityFilters.setSimilarFaces(filterState, session.getSource(), reference, referenceId, options);
        if (!keptFor(session, sessionManager, filterState, FilterStateService.SIMILAR_FACES)) {
            return Status.CANCEL_STATUS;
        }
        searchService.refreshByScore(session, FilterStateService.SIMILAR_FACES);
        return Status.OK_STATUS;
    }

    /**
     * Opens the options dialog of a similar faces search over {@code shell}
     * and waits for it, from the Job of the search: the dialog opens on the UI
     * thread unless the window is gone or {@code session} is no longer the
     * open one.
     *
     * @return the options chosen on OK, or null
     */
    private static FaceOptions chooseFaceOptions(Shell shell, ReferenceFaces faces,
            ICaseSessionManager sessionManager, CaseSession session, UISynchronize uiSync) {
        AtomicReference<FaceOptions> choice = new AtomicReference<>();
        uiSync.syncExec(() -> {
            if (shell.isDisposed() || !isOpen(sessionManager, session)) {
                return;
            }
            SimilarFacesOptionsDialog dialog = new SimilarFacesOptionsDialog(shell, faces,
                    SimilarityFilters.faceOptions());
            if (dialog.open() == Window.OK) {
                choice.set(dialog.getChoice());
            }
        });
        return choice.get();
    }

    /**
     * Similar documents from the highlighted item, asking the match percent
     * like the legacy menu (needs stored term vectors).
     */
    public static void searchSimilarDocuments(Shell shell, ItemId reference, ICaseSessionManager sessionManager,
            FilterStateService filterState, SearchService searchService, UISynchronize uiSync) {
        InputDialog dialog = new InputDialog(shell, Messages.getString("MenuClass.FindSimilarDocs"),
                Messages.getString("MenuListener.SimilarityLabel"), String.valueOf(DEFAULT_DOC_SIMILARITY_PERCENT),
                text -> {
                    try {
                        int value = Integer.parseInt(text.trim());
                        return value >= 0 && value <= 100 ? null : "";
                    } catch (NumberFormatException e) {
                        return "";
                    }
                });
        if (dialog.open() != Window.OK) {
            return;
        }
        int percent = Integer.parseInt(dialog.getValue().trim());
        runWithItem(shell, reference, sessionManager, uiSync, (session, source, item, monitor) -> {
            Query query = SimilarityFilters
                    .similarDocument(source, new iped.engine.data.ItemId(reference.sourceId(), reference.id()),
                            percent)
                    .getQuery();
            if (query == null) {
                LOGGER.info("Similar document query unavailable (term vectors not stored?)");
                return Status.OK_STATUS;
            }
            filterState.setQueryFilter(FilterStateService.SIMILAR_DOCUMENT, query,
                    Messages.getString("FilterValue.SimilarDocument") + " (" + percent + "%): " + item.getName());
            if (!keptFor(session, sessionManager, filterState, FilterStateService.SIMILAR_DOCUMENT)) {
                return Status.CANCEL_STATUS;
            }
            searchService.refresh();
            return Status.OK_STATUS;
        });
    }

    /**
     * Takes out only the similar images or similar faces filter of
     * {@code slot} and lists the results again: the click on the control of
     * that filter in the filters panel (task T199, inventory SI-06), as the
     * click on the legacy panel of the filter does
     * ({@code SimilarImagesFilterActions.clear(true)},
     * {@code SimilarImagesFilterActions.java:39-51}, and
     * {@code SimilarFacesFilterPanel.clearFilterAndUpdate}). The other filters
     * stay; the sort keys the score of the search replaced come back while the
     * table is still sorted by score, through the slot-cleared notice of the
     * filters (task T173, {@link SearchService#refreshByScore}). Nothing
     * happens when the slot holds no filter, as the legacy clears only a set
     * reference. UI thread.
     *
     * @param slot {@link FilterStateService#SIMILAR_IMAGES} or
     *             {@link FilterStateService#SIMILAR_FACES}
     */
    public static void clearSimilarity(String slot, FilterStateService filterState, SearchService searchService) {
        if (!filterState.getActiveFilters().containsKey(slot)) {
            return;
        }
        filterState.clear(slot);
        SearchJobs.refresh(searchService);
    }

    /**
     * The image file of an external search: the file dialog of the legacy
     * search (its title and a single filter named "Image" or "Face" that
     * accepts every file), or the test hook. UI thread.
     *
     * @return the chosen file, or null when the dialog was canceled
     */
    private static Path chooseImage(Shell shell, String titleKey, String filterKey) {
        String preset = System.getProperty(EXTERNAL_FILE_PROP);
        if (preset != null && !preset.isBlank()) {
            return Path.of(preset.trim());
        }
        FileDialog dialog = new FileDialog(shell, SWT.OPEN);
        dialog.setText(legacy(titleKey));
        dialog.setFilterNames(new String[] { legacy(filterKey) });
        dialog.setFilterExtensions(new String[] { "*" });
        String chosen = dialog.open();
        return chosen == null ? null : Path.of(chosen);
    }

    /** The engine id of {@code item}, an item of the case. */
    private static IItemId engineId(ItemId item) {
        return new iped.engine.data.ItemId(item.sourceId(), item.id());
    }

    /** Module folder ({@code <case>/iped}) of the first case of the session, which holds the scripts. */
    private static File moduleDir(IPEDMultiSource source) {
        return source.getAtomicSources().get(0).getModuleDir();
    }

    /**
     * A legacy text of the desktop catalog: the catalogs keep the legacy texts
     * escaped for {@code MessageFormat} (e.g. {@code d''ouvrir} in French),
     * because the legacy {@code Messages.getString(key, args...)} formats every
     * lookup.
     */
    private static String legacy(String key) {
        return Messages.getString(key, new Object[0]);
    }

    /** Opens a message dialog over {@code shell} on the UI thread, unless the window is gone. */
    private static void showMessage(Shell shell, UISynchronize uiSync, int kind, String title, String message) {
        uiSync.asyncExec(() -> {
            if (!shell.isDisposed()) {
                MessageDialog.open(kind, shell, title, message, SWT.NONE);
            }
        });
    }

    private interface ItemAction {
        /** The search from {@code item} of the case of {@code session}; the status of the Job. */
        IStatus run(CaseSession session, IPEDMultiSource source, IItem item, IProgressMonitor monitor)
                throws Exception;
    }

    private interface SourceAction {
        IStatus run(CaseSession session, IProgressMonitor monitor) throws Exception;
    }

    /**
     * Whether {@code session} is still the open one. The reference of an
     * external search may take seconds (ImageMagick, the first face
     * recognition): a filter bound to the source of a case closed meanwhile
     * must not reach the case opened after it, so the external searches set
     * their filter only while this holds, and cancel otherwise.
     */
    private static boolean isOpen(ICaseSessionManager sessionManager, CaseSession session) {
        return sessionManager.getSession() == session;
    }

    /**
     * Whether the filter a search of {@code session} has just set in
     * {@code slot} stays (task T156): yes while {@code session} is still the
     * open one. When it was closed or replaced while the search set the
     * filter, the slot is cleared again, as the close cleared it: a filter
     * bound to the source of the case that is gone must not reach the case
     * opened since.
     */
    private static boolean keptFor(CaseSession session, ICaseSessionManager sessionManager,
            FilterStateService filterState, String slot) {
        if (isOpen(sessionManager, session)) {
            return true;
        }
        filterState.clear(slot);
        LOGGER.debug("Similarity search canceled: the case session was closed or replaced, filter {} removed", slot);
        return false;
    }

    /**
     * The status of a search of {@code session} that failed with {@code e}
     * (task T156): a cancellation when the case session was closed or
     * replaced meanwhile — a {@link SessionClosedException} of the search
     * service, or any failure once {@code session} is no longer the open one,
     * most likely the read of its closed source — and an error otherwise.
     */
    private static IStatus failed(Exception e, ICaseSessionManager sessionManager, CaseSession session) {
        if (e instanceof SessionClosedException || !isOpen(sessionManager, session)) {
            LOGGER.debug("Similarity search canceled: the case session was closed or replaced", e);
            return Status.CANCEL_STATUS;
        }
        LOGGER.error("Similarity search failed", e);
        return Status.error(e.getMessage(), e);
    }

    /**
     * Item resolution + engine search run in a Job (Principle V). The item is
     * one of the case open when the action is chosen: the Job resolves it only
     * in that session, and cancels once another case is open (task T156).
     */
    private static void runWithItem(Shell shell, ItemId reference, ICaseSessionManager sessionManager,
            UISynchronize uiSync, ItemAction action) {
        CaseSession session = sessionManager.getSession();
        if (reference == null || session == null) {
            return;
        }
        Job job = Job.create(Messages.getString("SearchBar.Searching"), (IProgressMonitor monitor) -> {
            try {
                if (!isOpen(sessionManager, session)) {
                    return Status.CANCEL_STATUS;
                }
                IPEDMultiSource source = session.getSource();
                IItem item = source.getItemByItemId(
                        new iped.engine.data.ItemId(reference.sourceId(), reference.id()));
                if (item == null) {
                    return Status.OK_STATUS;
                }
                if (monitor.isCanceled() || !isOpen(sessionManager, session)) {
                    return Status.CANCEL_STATUS;
                }
                return action.run(session, source, item, monitor);
            } catch (Exception e) {
                return failed(e, sessionManager, session);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    /**
     * An external search over the session open when it is chosen, in a Job
     * (Principle V); the action checks {@link #isOpen} before it sets its
     * filter and {@link #keptFor} after it, and the Job cancels once another
     * case is open (task T156).
     */
    private static void runWithSource(String name, ICaseSessionManager sessionManager, SourceAction action) {
        CaseSession session = sessionManager.getSession();
        if (session == null) {
            return;
        }
        Job job = Job.create(name, (IProgressMonitor monitor) -> {
            try {
                if (!isOpen(sessionManager, session)) {
                    return Status.CANCEL_STATUS;
                }
                return action.run(session, monitor);
            } catch (Exception e) {
                return failed(e, sessionManager, session);
            }
        });
        job.setUser(true);
        job.schedule();
    }

}
