package iped.rcp.core.bookmarks;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectStreamConstants;
import java.io.StreamCorruptedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Collator;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeSet;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;

import iped.data.IItemId;
import iped.data.IMultiBookmarks;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.engine.data.ItemIdSet;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.rcp.api.IBookmarkService;
import iped.rcp.api.ItemId;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.awt.AwtBookmarkValues;
import iped.rcp.core.events.IUiEventPublisher;
import iped.rcp.core.search.KeywordImport;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionClosedException;
import iped.rcp.core.session.SessionReloadListener;
import iped.search.IMultiSearchResult;

/**
 * Bookmark service over the engine's {@link IMultiBookmarks} (tasks
 * T021/T064, FR-005/FR-014, SC-009): the ONLY write path of the UI layer.
 * Persistence keeps the current on-disk format and discipline — every
 * mutation is followed by the engine's asynchronous state save
 * ({@code SaveStateThread}), exactly like the current UI; tests and shutdown
 * use {@link #flush()} for a synchronous save.
 *
 * <p>
 * Every mutation publishes {@link UiEventTopics#BOOKMARKS_CHANGED} with the
 * bookmark name (or {@code null} for bulk changes such as checked-state
 * edits), except the messages selected in the chat viewer
 * ({@link #setChatMessageSelected}), which no view shows.
 *
 * <p>
 * The "check/uncheck all" box of the search bar (task T185) counts through
 * {@link #checkedCount()} and acts through {@link #checkAll(CaseSession)} and
 * {@link #clearChecked(CaseSession)}.
 *
 * <p>
 * The bookmark table of the report wizard (task T226) reads the report mark
 * of each bookmark through {@link #isInReport(String)} and writes it to the
 * case at each click through {@link #setInReport(CaseSession, String, boolean)}.
 */
@Component(service = { IBookmarkService.class, BookmarkService.class })
public class BookmarkService implements IBookmarkService {

    /**
     * System property naming the file of the bookmark color memory instead of
     * the legacy {@code ~/.iped/bkmclr.dat} (tests, which must not touch the
     * memory of the user).
     */
    public static final String COLOR_MEMO_FILE_PROP = "iped.rcp.bookmarkcolors.file";

    @Reference
    private ICaseSessionManager sessionManager;

    /** Optional so the service also runs headless (parity harness). */
    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.STATIC)
    private IUiEventPublisher eventPublisher;

    private Runnable reloadUnsubscriber;

    /**
     * Near-live integration (T063): the reloaded source loads the bookmark
     * state fresh from disk, so any pending asynchronous save must land
     * BEFORE the new source opens, or recent edits would be silently lost.
     */
    private final SessionReloadListener reloadListener = new SessionReloadListener() {
        @Override
        public void beforeReload() {
            try {
                flush();
            } catch (RuntimeException e) {
                // read-only media or already-closing session: nothing to save
            }
        }
    };

    /** DS constructor. */
    public BookmarkService() {
    }

    /** Headless harness constructor (no OSGi injection). */
    public BookmarkService(ICaseSessionManager sessionManager) {
        this.sessionManager = sessionManager;
        activate();
    }

    @Activate
    void activate() {
        if (sessionManager != null) {
            reloadUnsubscriber = sessionManager.addReloadListener(reloadListener);
        }
    }

    @Deactivate
    void deactivate() {
        if (reloadUnsubscriber != null) {
            reloadUnsubscriber.run();
            reloadUnsubscriber = null;
        }
    }

    @Override
    public List<String> getBookmarkNames() {
        return new ArrayList<>(new TreeSet<>(bookmarks().getBookmarkSet()));
    }

    @Override
    public void createBookmark(String name) {
        if (!bookmarks().getBookmarkSet().contains(name)) {
            bookmarks().newBookmark(name);
            save(name);
        }
    }

    @Override
    public void renameBookmark(String oldName, String newName) {
        bookmarks().renameBookmark(oldName, newName);
        save(newName);
    }

    @Override
    public void deleteBookmark(String name) {
        bookmarks().delBookmark(name);
        save(name);
    }

    @Override
    public void addToBookmark(String name, Collection<ItemId> items) {
        if (!bookmarks().getBookmarkSet().contains(name)) {
            bookmarks().newBookmark(name);
        }
        bookmarks().addBookmark(toEngineIds(items), name);
        save(name);
    }

    @Override
    public void removeFromBookmark(String name, Collection<ItemId> items) {
        bookmarks().removeBookmark(toEngineIds(items), name);
        save(name);
    }

    @Override
    public Collection<ItemId> getBookmarkItems(String name) {
        try {
            // same listing path as the current UI: filter a match-all result
            // through the bookmark (works uniformly for multicase)
            MultiSearchResult all = new IPEDSearcher(source(), "*").multiSearch();
            IMultiSearchResult members = bookmarks().filterBookmarks(all, Set.of(name));
            List<ItemId> ids = new ArrayList<>(members.getLength());
            for (IItemId member : members.getIterator()) {
                ids.add(new ItemId(member.getSourceId(), member.getId()));
            }
            return ids;
        } catch (IOException e) {
            throw new IllegalStateException("Error listing bookmark items: " + name, e);
        }
    }

    @Override
    public Optional<String> getComment(String name) {
        String comment = bookmarks().getBookmarkComment(name);
        return comment == null || comment.isEmpty() ? Optional.empty() : Optional.of(comment);
    }

    @Override
    public void setComment(String name, String comment) {
        bookmarks().setBookmarkComment(name, comment);
        save(name);
    }

    /**
     * The engine keeps the color as {@code java.awt.Color}: the headless
     * boundary ({@link AwtBookmarkValues}, T122) converts it.
     */
    @Override
    public Optional<Integer> getColor(String name) {
        OptionalInt rgb = AwtBookmarkValues.color(bookmarks(), name);
        return rgb.isPresent() ? Optional.of(rgb.getAsInt()) : Optional.empty();
    }

    @Override
    public void setColor(String name, int rgb) {
        AwtBookmarkValues.setColor(bookmarks(), name, rgb);
        save(name);
    }

    // ------------------------------------------------------------------
    // Internal surface consumed by the workbench parts (not extension API)
    // ------------------------------------------------------------------

    /** Item count of a bookmark, without materializing its members. */
    public int getBookmarkCount(String name) {
        return bookmarks().getBookmarkCount(name);
    }

    /** Bookmark names of one item (results table bookmark column). */
    public List<String> getBookmarksOf(ItemId item) {
        return bookmarks().getBookmarkList(toEngineId(item));
    }

    /** Checked (checkbox) state of an item — current selection semantics. */
    public boolean isChecked(ItemId item) {
        return bookmarks().isChecked(toEngineId(item));
    }

    /** Sets the checked state of an item and schedules the async save. */
    public void setChecked(ItemId item, boolean checked) {
        bookmarks().setChecked(checked, toEngineId(item));
        save(null);
    }

    /**
     * Bulk checked-state update with a single save/event at the end — the
     * legacy multi-setting discipline of the check-with-related shortcuts
     * (T046, FR-021).
     */
    public void setCheckedEngine(Collection<IItemId> engineIds, boolean checked) {
        IMultiBookmarks marks = bookmarks();
        for (IItemId id : engineIds) {
            marks.setChecked(checked, id);
        }
        save(null);
    }

    /** Total of checked items in the session. */
    public int getTotalChecked() {
        return bookmarks().getTotalChecked();
    }

    // ------------------------------------------------------------------
    // "Check/uncheck all" box of the search bar (task T185)
    // ------------------------------------------------------------------

    /**
     * The checked items and the items of the open session, the counter of the
     * "check/uncheck all" box of the search bar (task T185, inventory TB-15;
     * legacy {@code BookmarksController.updateUI},
     * {@code BookmarksController.java:97-99}): the totals of every case of a
     * multicase, as the engine sums them. Reads two counters in memory, without
     * I/O.
     *
     * @return the counts, or {@code null} when no case is open
     */
    public CheckedCount checkedCount() {
        CaseSession session = sessionManager != null ? sessionManager.getSession() : null;
        if (session == null) {
            return null;
        }
        IPEDMultiSource source = session.getSource();
        return new CheckedCount(source.getMultiBookmarks().getTotalChecked(), source.getTotalItems());
    }

    /**
     * "Check all" of the box of the search bar (task T185, legacy
     * {@code AppListener.java:166-181} with no item checked): checks every item
     * of every case of {@code session}, also the ones the listing does not show
     * ({@code IMultiBookmarks.checkAll}, which goes over the whole case), then
     * saves once and publishes one change, which the results views repaint.
     * Long on a large case: never on the UI thread.
     *
     * @throws SessionClosedException when {@code session} is not the open
     *                                session, or stops being it before the
     *                                items are checked: nothing is written
     */
    public void checkAll(CaseSession session) {
        setAllChecked(session, true);
    }

    /**
     * "Uncheck all" of the box of the search bar (task T185, legacy
     * {@code AppListener.java:166-181} after "Yes"): unchecks every item of
     * every case of {@code session} ({@code IMultiBookmarks.clearChecked}),
     * then saves once and publishes one change.
     *
     * @throws SessionClosedException when {@code session} is not the open
     *                                session, or stops being it before the
     *                                items are unchecked: nothing is written
     */
    public void clearChecked(CaseSession session) {
        setAllChecked(session, false);
    }

    /**
     * Checks or unchecks every item of {@code session} on the source it reads
     * between two near-live reloads ({@link ICaseSessionManager#runBetweenReloads}):
     * a reload saves the bookmarks of the source it replaces before it opens
     * the new one, so a change made to the replaced source in between would
     * never reach the new one.
     */
    private void setAllChecked(CaseSession session, boolean checked) {
        Objects.requireNonNull(session, "session");
        if (sessionManager == null || sessionManager.getSession() != session) {
            throw new SessionClosedException("The case session of the action is no longer open");
        }
        boolean[] done = new boolean[1];
        sessionManager.runBetweenReloads(() -> {
            if (sessionManager.getSession() != session) {
                return;
            }
            IMultiBookmarks marks = session.getSource().getMultiBookmarks();
            if (checked) {
                marks.checkAll();
            } else {
                marks.clearChecked();
            }
            marks.saveState();
            done[0] = true;
        });
        if (!done[0]) {
            throw new SessionClosedException("The case session was closed before its items were "
                    + (checked ? "checked" : "unchecked"));
        }
        publish(null);
    }

    // ------------------------------------------------------------------
    // The bookmarks of the report (task T226)
    // ------------------------------------------------------------------

    /**
     * Whether bookmark {@code name} is marked to go into the report (task
     * T226, inventory EX-03; legacy {@code ReportDialog.updateList},
     * {@code ReportDialog.java:147-158}, {@code multiBookmarks.isInReport}):
     * the mark the bookmark table of the report wizard opens with. In a
     * multicase, whether some case marks it, as the engine answers.
     */
    public boolean isInReport(String name) {
        return bookmarks().isInReport(name);
    }

    /**
     * Marks bookmark {@code name} to go into the report or not, saves the
     * bookmarks of the case and publishes the change (task T226, inventory
     * EX-03; legacy {@code ReportDialog.tableChanged},
     * {@code ReportDialog.java:384-393}: {@code setInReport} and
     * {@code saveState()} at each click), so the mark stays for the next report
     * and for the other UI, in the bookmark file of the case and its format
     * (FR-005). The mark is set on the source the session reads between two
     * near-live reloads ({@link ICaseSessionManager#runBetweenReloads}), as
     * {@link #checkAll} does: a reload saves the bookmarks of the source it
     * replaces before it opens the new one. A bookmark deleted meanwhile is
     * left out, not marked. Never on the UI thread.
     *
     * @throws SessionClosedException when {@code session} is not the open
     *                                session, or stops being it before the
     *                                mark is set: nothing is written
     */
    public void setInReport(CaseSession session, String name, boolean inReport) {
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(name, "name");
        if (sessionManager == null || sessionManager.getSession() != session) {
            throw new SessionClosedException("The case session of the report is no longer open");
        }
        // null: the session was closed; false: the bookmark is gone; true: marked and saved
        Boolean[] written = new Boolean[1];
        sessionManager.runBetweenReloads(() -> {
            if (sessionManager.getSession() != session) {
                return;
            }
            IMultiBookmarks marks = session.getSource().getMultiBookmarks();
            written[0] = marks.getBookmarkSet().contains(name);
            if (written[0]) {
                marks.setInReport(name, inReport);
                marks.saveState();
            }
        });
        if (written[0] == null) {
            throw new SessionClosedException("The case session was closed before the bookmark " + name
                    + " was marked for the report");
        }
        if (written[0]) {
            publish(name);
        }
    }

    // ------------------------------------------------------------------
    // Messages selected in the chat viewer (task T112)
    // ------------------------------------------------------------------

    /**
     * Whether message {@code messageId} of chat {@code chat} is selected
     * (inventory VW-15; legacy {@code MessageSelectorImpl.isMessageSelected}):
     * the state the chat viewer shows on the check box of the message.
     */
    public boolean isChatMessageSelected(ItemId chat, String messageId) {
        return bookmarks().isChatMessageSelected(toEngineId(chat), messageId);
    }

    /**
     * Selects or unselects message {@code messageId} of chat {@code chat},
     * then schedules the asynchronous state save, as the legacy
     * {@code MessageSelectorImpl.selectMessage}
     * ({@code IMultiBookmarks.setChatMessageSelected} + {@code saveState}).
     * The state goes to the bookmarks file of the case ({@code chatsMsgs} of
     * the engine's {@code BitmapBookmarks}), the one the Swing UI reads, and
     * the {@code [Chats with Selected Messages]} filter keeps the chats with a
     * selected message ({@code ComboFilters}). No change event: no view shows
     * the selected messages but the chat viewer that sets them, and the legacy
     * notifies nothing either.
     */
    public void setChatMessageSelected(ItemId chat, String messageId, boolean selected) {
        Objects.requireNonNull(messageId, "messageId");
        IMultiBookmarks marks = bookmarks();
        marks.setChatMessageSelected(selected, toEngineId(chat), messageId);
        marks.saveState();
    }

    // ------------------------------------------------------------------
    // Bookmark manager datasets and bookmark files (task T153)
    // ------------------------------------------------------------------

    /**
     * The checked items of the session, the "checked items" dataset of the
     * bookmark manager (inventory BM-03): a port of the legacy
     * {@code BookmarksManager.getUniqueSelectedIds} ({@code :530-554}), source
     * by source and in index order, each item once. The legacy reads the
     * checked state of each atomic source ({@code IPEDSource.getBookmarks()}),
     * which a "Load bookmarks" leaves behind the loaded state; this reads the
     * state of the session ({@link IMultiBookmarks#isChecked}), the one the
     * results views show (DV-53).
     */
    public List<IItemId> getCheckedItems() {
        IPEDMultiSource source = source();
        IMultiBookmarks marks = source.getMultiBookmarks();
        List<IItemId> checked = new ArrayList<>(marks.getTotalChecked());
        List<IPEDSource> sources = source.getAtomicSources();
        for (int sourceId = 0; sourceId < sources.size(); sourceId++) {
            IPEDSource atomic = sources.get(sourceId);
            int finalSourceId = sourceId;
            BitSet seen = new BitSet();
            atomic.getLuceneIdStream().forEach(luceneId -> {
                int id = atomic.getId(luceneId);
                if (!seen.get(id) && marks.isChecked(new iped.engine.data.ItemId(finalSourceId, id))) {
                    checked.add(new iped.engine.data.ItemId(finalSourceId, id));
                    seen.set(id);
                }
            });
        }
        return checked;
    }

    /**
     * "Add duplicates (hash)" of the bookmark manager: appends to
     * {@code items} the other items with the hash of one of them
     * ({@link BookmarkDuplicates#addDuplicates}).
     *
     * @return how many duplicates were added
     */
    public int addDuplicates(List<IItemId> items, BookmarkDuplicates.Progress progress) throws IOException {
        return BookmarkDuplicates.addDuplicates(source(), items, progress);
    }

    /**
     * "Import keywords" of the results context menu (task T153, inventory
     * BU-06): searches each keyword in the open case and bookmarks the hits as
     * asked ({@link KeywordImport#run}), then saves the bookmarks and publishes
     * one change when they were asked for (legacy
     * {@code KeywordListImporter.done}). In near-live mode the import follows
     * the source of the session: a reload during the import flushes the
     * bookmarks of the replaced source ({@link #flush}) before the new source
     * loads them, the next keywords go to the new source, and the save at the
     * end is the one of the source of the session then, never the one of a
     * replaced source, whose state would overwrite the bookmarks changed since
     * the reload. The hits of a keyword searched while a reload replaced the
     * source reach the replaced source after its flush, and the new source
     * never gets them: so, between two reloads
     * ({@link ICaseSessionManager#runBetweenReloads}), everything the import
     * added is added again to the source of the session before the save
     * (review of the wave 3 integration; adding is idempotent).
     *
     * @throws SessionClosedException
     *             when no case is open, or when the case was closed or
     *             replaced by another one during the import: its searches
     *             failed from then on, so nothing is saved and the caller
     *             treats it as a cancellation
     */
    public KeywordImport.Outcome importKeywords(List<String> keywords, String prefix, String fileName,
            boolean listBookmark, boolean keywordBookmarks, KeywordImport.Progress progress) {
        return importKeywords(keywords, prefix, fileName, listBookmark, keywordBookmarks, progress,
                KeywordImport.DEFAULT_SEARCHER);
    }

    /**
     * {@link #importKeywords(List, String, String, boolean, boolean, KeywordImport.Progress)}
     * with the search of each keyword (tests).
     */
    KeywordImport.Outcome importKeywords(List<String> keywords, String prefix, String fileName,
            boolean listBookmark, boolean keywordBookmarks, KeywordImport.Progress progress,
            KeywordImport.Searcher searcher) {
        CaseSession session = sessionManager != null ? sessionManager.getSession() : null;
        if (session == null) {
            throw new SessionClosedException("No case session is open");
        }
        // a case closed or replaced stops the import before the next keyword
        KeywordImport.Progress guarded = new KeywordImport.Progress() {

            @Override
            public boolean isCanceled() {
                return progress.isCanceled() || sessionManager.getSession() != session;
            }

            @Override
            public void setMaximum(long max) {
                progress.setMaximum(max);
            }

            @Override
            public void setProgress(long done) {
                progress.setProgress(done);
            }
        };
        KeywordImport.Additions additions = new KeywordImport.Additions();
        KeywordImport.Outcome outcome = KeywordImport.run(session::getSource, keywords, prefix, fileName,
                listBookmark, keywordBookmarks, guarded, searcher, additions);
        if (sessionManager.getSession() != session) {
            throw new SessionClosedException("The case session was closed during the keyword import");
        }
        if (listBookmark || keywordBookmarks) {
            sessionManager.runBetweenReloads(() -> {
                IMultiBookmarks marks = session.getSource().getMultiBookmarks();
                additions.applyTo(marks);
                marks.saveState();
            });
            publish(null);
        }
        return outcome;
    }

    /**
     * Adds {@code items} to (or removes them from) each bookmark of
     * {@code names}, then saves once and publishes one change, as the legacy
     * manager does with its "Add" and "Remove" ({@code BookmarksManager.bookmark},
     * {@code :556-583}). A bookmark deleted meanwhile is left out, not created
     * again.
     */
    public void applyToBookmarks(Collection<IItemId> items, Collection<String> names, boolean add) {
        IMultiBookmarks marks = bookmarks();
        ItemIdSet ids = new ItemIdSet();
        ids.addAll(items);
        Set<String> existing = marks.getBookmarkSet();
        for (String name : names) {
            if (!existing.contains(name)) {
                continue;
            }
            if (add) {
                marks.addBookmark(ids, name);
            } else {
                marks.removeBookmark(ids, name);
            }
        }
        save(names.size() == 1 ? names.iterator().next() : null);
    }

    /**
     * "New" of the bookmark manager ({@code BookmarksManager.java:446-453}):
     * creates the bookmark with its initial color ({@link #initialColor}),
     * unless the case has it.
     *
     * @return whether the bookmark was created
     */
    public boolean newBookmark(String name) {
        IMultiBookmarks marks = bookmarks();
        if (marks.getBookmarkSet().contains(name)) {
            return false;
        }
        marks.newBookmark(name);
        AwtBookmarkValues.setColor(marks, name, initialColor(name));
        save(name);
        return true;
    }

    /**
     * The color a new bookmark of the manager gets (inventory BM-07): the one
     * the color memory keeps for its name, else the first standard color the
     * bookmarks of the case do not use, from a start given by the name
     * ({@link BookmarkColors#initialColor}). The memory is the file of the
     * legacy manager, {@code ~/.iped/bkmclr.dat}, read through the headless
     * boundary ({@link AwtBookmarkValues}); {@link #COLOR_MEMO_FILE_PROP}
     * replaces it.
     */
    public int initialColor(String name) {
        return BookmarkColors.initialColor(AwtBookmarkValues.colorMemoKey(name),
                AwtBookmarkValues.usedColors(bookmarks()), AwtBookmarkValues.readColorMemo(colorMemoFile()));
    }

    /**
     * Remembers {@code rgb} as the color of the bookmark name in the color
     * memory, as the legacy "Edit" does when it changes the color of a
     * bookmark ({@code BookmarksManager.java:514-519},
     * {@code BookmarkColorsUtil.storeNameToColor}).
     */
    public void rememberColor(String name, int rgb) {
        AwtBookmarkValues.storeColorMemo(colorMemoFile(), name, rgb);
    }

    /**
     * The color memory of the bookmark manager: the file of
     * {@link #COLOR_MEMO_FILE_PROP} when set, else the legacy
     * {@code ~/.iped/bkmclr.dat}, shared with the Swing UI.
     */
    public static Path colorMemoFile() {
        String override = System.getProperty(COLOR_MEMO_FILE_PROP);
        return override != null && !override.isBlank() ? Path.of(override.trim())
                : AwtBookmarkValues.colorMemoFile();
    }

    /**
     * "Load bookmarks" ({@code BookmarksController.askAndLoadState}, inventory
     * BM-06): the bookmarks of the session become the ones of a file written
     * by "Save bookmarks" of either UI, in the current format
     * ({@link IMultiBookmarks#loadState(File)}), and the views follow the
     * change. As in the legacy, loading does not write the bookmark file of the
     * case: the next change does.
     *
     * @throws IllegalArgumentException
     *             when the file belongs to another case ("Incompatible state
     *             file!" of the engine)
     * @throws StreamCorruptedException
     *             when the file is not a file of serialized objects, checked
     *             before the engine reads it: the engine leaves such a file
     *             open until the next garbage collection
     *             ({@code Util.readObject} opens the object stream outside of
     *             its {@code try}), which on Windows keeps it from being
     *             deleted or replaced
     */
    public void loadBookmarks(File file) throws IOException, ClassNotFoundException {
        checkSerializedObjects(file);
        bookmarks().loadState(file);
        publish(null);
    }

    /** Fails unless the file starts with the header of the Java serialization. */
    private static void checkSerializedObjects(File file) throws IOException {
        try (InputStream in = Files.newInputStream(file.toPath());
                DataInputStream data = new DataInputStream(in)) {
            if (data.readShort() == ObjectStreamConstants.STREAM_MAGIC
                    && data.readShort() == ObjectStreamConstants.STREAM_VERSION) {
                return;
            }
        } catch (EOFException e) {
            // shorter than the header
        }
        throw new StreamCorruptedException("Not a bookmark file: " + file);
    }

    /**
     * "Save bookmarks" ({@code BookmarksController.askAndSaveState}): writes
     * the bookmarks of the session to {@code file}, in the current format
     * ({@link IMultiBookmarks#saveState(File)}).
     */
    public void saveBookmarks(File file) throws IOException {
        bookmarks().saveState(file);
    }

    // ------------------------------------------------------------------
    // Quick bookmark keys (task T108, inventory KB-04)
    // ------------------------------------------------------------------
    // A key is an SWT accelerator (modifier bits plus the key code of SWT key
    // events). The case keeps it as the javax.swing.KeyStroke of the legacy
    // bookmark manager; the boundary converts it (AwtBookmarkValues, T122).

    /**
     * The key of a bookmark as the legacy bookmark manager lists it after the
     * name ({@code "ctrl K"}), empty when it has none.
     */
    public Optional<String> getKeyText(String name) {
        return AwtBookmarkValues.keyText(bookmarks(), name);
    }

    /** The key of a bookmark as an SWT accelerator, empty when it has none or it has no SWT counterpart. */
    public OptionalInt getKey(String name) {
        return AwtBookmarkValues.swtAccelerator(bookmarks(), name);
    }

    /** Whether the key of a bookmark is {@code accelerator}. */
    public boolean hasKey(String name, int accelerator) {
        return AwtBookmarkValues.hasKey(bookmarks(), name, accelerator);
    }

    /**
     * The bookmark of a typed key, looked up as the legacy manager does: the
     * key of a bookmark selects it, and so does that key with Alt (which
     * removes from the bookmark). With equal keys the last bookmark of the
     * legacy list order wins ({@link #legacyListOrder}).
     */
    public Optional<String> getBookmarkOfKey(int accelerator) {
        IMultiBookmarks marks = bookmarks();
        return AwtBookmarkValues.bookmarkOfKey(marks, legacyListOrder(marks.getBookmarkSet()), accelerator);
    }

    /**
     * Whether some bookmark has a single key, a digit or a letter without
     * Ctrl, Alt or Shift: the type-to-find of the results table is off then
     * (task T169, legacy {@code BookmarksManager.hasSingleKeyShortcut}).
     */
    public boolean hasSingleKeyShortcut() {
        IMultiBookmarks marks = bookmarks();
        return AwtBookmarkValues.hasSingleKeyShortcut(marks, marks.getBookmarkSet());
    }

    /** Whether {@code accelerator} can be stored as a bookmark key (it has an AWT counterpart). */
    public boolean isStorableKey(int accelerator) {
        return AwtBookmarkValues.isStorableKey(accelerator);
    }

    /**
     * Sets the key of a bookmark, replacing its key, and saves as every
     * mutation does (legacy {@code removeKeyStroke} then {@code setKeyStroke},
     * {@code BookmarksManager.java:673-675,690-708}).
     *
     * @throws IllegalArgumentException when {@link #isStorableKey(int)} is false
     */
    public void setKey(String name, int accelerator) {
        if (!AwtBookmarkValues.isStorableKey(accelerator)) {
            throw new IllegalArgumentException("Not a bookmark key: 0x" + Integer.toHexString(accelerator));
        }
        IMultiBookmarks marks = bookmarks();
        marks.removeBookmarkKeyStroke(name);
        AwtBookmarkValues.setSwtAccelerator(marks, name, accelerator);
        save(name);
    }

    /** Removes the key of a bookmark and saves. */
    public void removeKey(String name) {
        bookmarks().removeBookmarkKeyStroke(name);
        save(name);
    }

    /**
     * The order of the bookmark list of the legacy manager
     * ({@code BookmarkAndKey.compareTo}: the collator of the default locale at
     * primary strength), which decides between equal keys.
     */
    private static List<String> legacyListOrder(Set<String> names) {
        Collator collator = Collator.getInstance();
        collator.setStrength(Collator.PRIMARY);
        List<String> ordered = new ArrayList<>(names);
        ordered.sort(collator);
        return ordered;
    }

    /** Synchronous state save (shutdown, tests). */
    public void flush() {
        bookmarks().saveState(true);
    }

    private IMultiBookmarks bookmarks() {
        return source().getMultiBookmarks();
    }

    private IPEDMultiSource source() {
        CaseSession session = sessionManager != null ? sessionManager.getSession() : null;
        if (session == null) {
            throw new IllegalStateException("No case session is open");
        }
        return session.getSource();
    }

    private Set<IItemId> toEngineIds(Collection<ItemId> items) {
        Set<IItemId> ids = new HashSet<>(items.size() * 2);
        for (ItemId item : items) {
            ids.add(toEngineId(item));
        }
        return ids;
    }

    private static IItemId toEngineId(ItemId item) {
        return new iped.engine.data.ItemId(item.sourceId(), item.id());
    }

    /** Async save (current SaveStateThread discipline) + change event. */
    private void save(String bookmarkName) {
        bookmarks().saveState();
        publish(bookmarkName);
    }

    /** The change event of the bookmarks, {@code null} for bulk changes. */
    private void publish(String bookmarkName) {
        IUiEventPublisher publisher = eventPublisher;
        if (publisher != null) {
            publisher.post(UiEventTopics.BOOKMARKS_CHANGED, bookmarkName);
        }
    }
}
