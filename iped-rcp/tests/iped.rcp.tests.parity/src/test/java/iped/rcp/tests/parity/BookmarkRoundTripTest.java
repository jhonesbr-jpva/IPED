package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import iped.data.IItemId;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.rcp.api.ItemId;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.filters.ComboFilters;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.search.IMultiSearchResult;

/**
 * Bookmark interoperability round-trip (task T064, SC-009/FR-005).
 *
 * <p>
 * <b>Ida</b>: bookmarks written through the RCP stack ({@code BookmarkService}
 * over the engine's {@code IMultiBookmarks}) and read by the engine on a flat
 * classpath in a SEPARATE plain JVM ({@link BookmarkStateDump}) — the exact
 * code path of the report generator. <b>Volta</b>: bookmarks written by the
 * plain-engine JVM and read back through the RCP stack. The full model is
 * compared: names (with accents), colors, comments, membership (CRC of ids),
 * checked selection. Includes a large bookmark (>= 100k items, exercising the
 * {@code BitmapBookmarks} representation), concurrent writers using the
 * current lock discipline ({@code SaveStateThread}) and an optional multicase
 * leg ({@code -Dcase.dir2}).
 *
 * <p>
 * The messages selected in the chat viewer (task T112, {@code chatsMsgs} of
 * {@code BitmapBookmarks}) make the same trip both ways, single case and
 * multicase: marked through {@code BookmarkService} and probed by the plain
 * engine ({@link BookmarkStateDump} {@code chats}), marked by the plain engine
 * as the Swing chat viewer marks them ({@code write-chats}) and read back
 * through {@code BookmarkService}. The engine does not check that the marked
 * item is a chat, so the legs mark messages of ordinary items of the case. The
 * same legs compare the {@code [Checked]} and
 * {@code [Chats with Selected Messages]} entries of the filter combo, applied
 * through {@code FilterStateService} ({@link ComboFilters}), with the engine
 * filters the Swing UI applies ({@code filterChecked} and
 * {@code filterChatsWithSelectedMessages} over the whole case), counted and
 * listed by the plain engine.
 *
 * <p>
 * Classpath note: the OSGi-context leg of SC-009 (service running inside the
 * real product/wrapper bundle) is exercised by the SWTBot flow (T014), which
 * creates a bookmark through the same service inside the launched product;
 * this harness provides the cross-process / cross-classpath comparison, which
 * a single OSGi JVM could not.
 *
 * <p>
 * The reference case is left as found: every bookmark created here carries
 * the {@code T064} prefix and is deleted at the end, and once the session is
 * closed the bookmark files the legs rewrote ({@code iped/bookmarks.iped} and
 * the backups the engine rotates into {@code iped/bkp/}, of both cases) are
 * put back byte for byte ({@link CaseBookmarkFiles}), which also brings back
 * the checked items the legs clear.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class BookmarkRoundTripTest {

    private static final String PREFIX = "T064 ";
    private static final String IDA_NAME = PREFIX + "ida àçãé éção";
    private static final String IDA_BIG_NAME = PREFIX + "ida-bitmap-100k";
    private static final String VOLTA_NAME = PREFIX + "volta nãção";
    private static final String CONC_NAME_A = PREFIX + "concorrente-A";
    private static final String CONC_NAME_B = PREFIX + "concorrente-B";

    private static final int IDA_RGB = 0x1A2B3C;
    private static final int VOLTA_RGB = 0xCC0044;

    /**
     * Ids of the chat messages the legs select (task T112): the plain dump
     * probes them, as the engine lists the chats with selected messages but
     * not their messages.
     */
    private static final List<String> MSG_IDS = List.of("T112-m1", "T112-m2", "T112-m3", "T112-m4", "T112-v1",
            "T112-v2");

    /** The items whose messages the chat legs select (ordinary items: the engine does not check). */
    private static ItemId chatA;
    private static ItemId chatB;
    private static ItemId chatC;
    private static ItemId chatD;

    private static ICaseSessionManager manager;
    private static CaseSession session;
    private static BookmarkService bookmarkService;
    private static SearchService searchService;
    /** The filter composition of the session and its search, for the entries of the filter combo (T112). */
    private static FilterStateService filterState;
    private static SearchService filteredSearch;
    private static String caseDir;
    private static CaseBookmarkFiles caseBookmarks;

    @BeforeAll
    static void openCase() throws Exception {
        caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping bookmark round-trip tests");
        manager = new CaseSessionService();
        session = manager.open(List.of(Path.of(caseDir)));
        // opening writes nothing; every leg below rewrites the bookmark files
        List<Path> cases = new ArrayList<>(session.getCasePaths());
        String caseDir2 = System.getProperty("case.dir2");
        if (caseDir2 != null && !caseDir2.isBlank()) {
            cases.add(Path.of(caseDir2)); // written by the multicase leg
        }
        caseBookmarks = CaseBookmarkFiles.snapshot(cases);
        bookmarkService = new BookmarkService(manager);
        searchService = new SearchService(manager);
        filterState = new FilterStateService(manager);
        filteredSearch = new SearchService(manager, filterState);
    }

    @AfterAll
    static void cleanup() throws Exception {
        if (session == null) {
            return;
        }
        try {
            try {
                for (String name : List.of(IDA_NAME, IDA_BIG_NAME, VOLTA_NAME, CONC_NAME_A, CONC_NAME_B)) {
                    if (bookmarkService.getBookmarkNames().contains(name)) {
                        bookmarkService.deleteBookmark(name);
                    }
                }
                // also drop the checked marks created by the legs above
                session.getSource().getMultiBookmarks().clearChecked();
                session.getSource().getMultiBookmarks().saveState(true);
            } finally {
                manager.close();
            }
        } finally {
            if (caseBookmarks != null) {
                caseBookmarks.restore();
            }
        }
    }

    @Test
    @Order(1)
    void idaRcpWritePlainEngineRead() throws Exception {
        List<ItemId> all = searchService.search("*", 0, Integer.MAX_VALUE);
        assertTrue(all.size() > 1, "reference case must have items");

        // regular bookmark with accents, color, comment and checked items
        List<ItemId> members = all.subList(0, Math.min(500, all.size()));
        bookmarkService.createBookmark(IDA_NAME);
        bookmarkService.addToBookmark(IDA_NAME, members);
        bookmarkService.setColor(IDA_NAME, IDA_RGB);
        bookmarkService.setComment(IDA_NAME, "comentário com acentuação");
        for (ItemId item : members.subList(0, Math.min(10, members.size()))) {
            bookmarkService.setChecked(item, true);
        }

        // large bookmark: >= 100k members exercises BitmapBookmarks
        int bigSize = Math.min(100_000, all.size());
        bookmarkService.createBookmark(IDA_BIG_NAME);
        bookmarkService.addToBookmark(IDA_BIG_NAME, all.subList(0, bigSize));

        session.getSource().getMultiBookmarks().saveState(true);

        // read in a separate flat-classpath JVM (report generator path)
        List<String> dump = runChild("dump", PREFIX + "ida", caseDir);
        assertEquals(expectedLine(IDA_NAME), findLine(dump, IDA_NAME),
                "plain engine JVM must read back the RCP-written bookmark identically");
        String bigLine = findLine(dump, IDA_BIG_NAME);
        assertEquals(bigSize, Integer.parseInt(bigLine.split("\\|")[2]),
                "large (bitmap) bookmark count must survive the round-trip");
    }

    @Test
    @Order(2)
    void voltaPlainEngineWriteRcpRead() throws Exception {
        // checked state is case-global (not per bookmark): reset it so the
        // count below isolates the child JVM's writes from the ida leg
        session.getSource().getMultiBookmarks().clearChecked();
        session.getSource().getMultiBookmarks().saveState(true);

        int nItems = 200;
        List<String> output = runChild("write", VOLTA_NAME, Integer.toString(VOLTA_RGB),
                "comentário plano", Integer.toString(nItems), caseDir);
        assertTrue(output.contains("WRITE_OK"), "plain engine writer must succeed: " + output);

        // reload the on-disk state written by the other process
        session.getSource().getMultiBookmarks().loadState();

        assertTrue(bookmarkService.getBookmarkNames().contains(VOLTA_NAME),
                "RCP stack must list the bookmark written by the plain engine");
        assertEquals(nItems, bookmarkService.getBookmarkItems(VOLTA_NAME).size());
        assertEquals(Optional.of(VOLTA_RGB), bookmarkService.getColor(VOLTA_NAME));
        assertEquals(Optional.of("comentário plano"), bookmarkService.getComment(VOLTA_NAME));
        long checked = bookmarkService.getBookmarkItems(VOLTA_NAME).stream()
                .filter(bookmarkService::isChecked).count();
        assertEquals(10, checked, "checked selection must survive the round-trip");
    }

    @Test
    @Order(3)
    void concurrentWritersFollowSaveStateDiscipline() throws Exception {
        List<ItemId> all = searchService.search("*", 0, 2_000);
        List<ItemId> firstHalf = all.subList(0, all.size() / 2);
        List<ItemId> secondHalf = all.subList(all.size() / 2, all.size());

        bookmarkService.createBookmark(CONC_NAME_A);
        bookmarkService.createBookmark(CONC_NAME_B);

        CountDownLatch start = new CountDownLatch(1);
        List<Throwable> failures = new ArrayList<>();
        Thread writerA = writer(start, failures, CONC_NAME_A, firstHalf);
        Thread writerB = writer(start, failures, CONC_NAME_B, secondHalf);
        writerA.start();
        writerB.start();
        start.countDown();
        writerA.join(TimeUnit.MINUTES.toMillis(2));
        writerB.join(TimeUnit.MINUTES.toMillis(2));
        assertTrue(failures.isEmpty(), "concurrent bookmark writers must not fail: " + failures);

        // current discipline: async saves queued on SaveStateThread, final
        // synchronous flush wins
        session.getSource().getMultiBookmarks().saveState(true);

        List<String> dump = runChild("dump", PREFIX + "concorrente", caseDir);
        assertEquals(firstHalf.size(), Integer.parseInt(findLine(dump, CONC_NAME_A).split("\\|")[2]));
        assertEquals(secondHalf.size(), Integer.parseInt(findLine(dump, CONC_NAME_B).split("\\|")[2]));
    }

    /**
     * Multicase leg (T158, inventory IB-06): a bookmark written through the
     * RCP stack over items of both cases of a multicase session is read by the
     * plain engine over the same case set with the same members, and each case
     * keeps its own share in its own bookmark file, read by the plain engine
     * opening that case alone.
     */
    @Test
    @Order(4)
    void multicaseRoundTrip() throws Exception {
        String caseDir2 = System.getProperty("case.dir2");
        assumeTrue(caseDir2 != null && !caseDir2.isBlank(), "-Dcase.dir2 not set, skipping multicase leg");

        ICaseSessionManager multiManager = new CaseSessionService();
        CaseSession multiSession = multiManager.open(List.of(Path.of(caseDir), Path.of(caseDir2)));
        try {
            BookmarkService multiBookmarks = new BookmarkService(multiManager);
            SearchService multiSearch = new SearchService(multiManager);
            String name = PREFIX + "multicase";
            // 150 items of each case: the first ones of the listing are all of the first case
            int perCase = 150;
            List<ItemId> members = new ArrayList<>();
            int[] taken = new int[2];
            for (ItemId item : multiSearch.search("*", 0, Integer.MAX_VALUE)) {
                if (taken[item.sourceId()] < perCase) {
                    taken[item.sourceId()]++;
                    members.add(item);
                }
            }
            assertEquals(perCase, taken[0], "items of the first case");
            assertEquals(perCase, taken[1], "items of the second case");
            try {
                multiBookmarks.createBookmark(name);
                multiBookmarks.addToBookmark(name, members);
                multiSession.getSource().getMultiBookmarks().saveState(true);

                List<String> dump = runChild("dump", name, caseDir, caseDir2);
                String[] line = findLine(dump, name).split("\\|");
                assertEquals(members.size(), Integer.parseInt(line[2]),
                        "multicase bookmark must be readable by the plain engine over the same case set");
                assertEquals(Long.toString(BookmarkStateDump.membershipCrc(asResult(members))), line[6],
                        "the plain engine must read the same members, in both cases");

                assertEquals(perCase, Integer.parseInt(findLine(runChild("dump", name, caseDir), name).split("\\|")[2]),
                        "the share of the first case must be in its own bookmark file");
                assertEquals(perCase, Integer.parseInt(findLine(runChild("dump", name, caseDir2), name).split("\\|")[2]),
                        "the share of the second case must be in its own bookmark file");
            } finally {
                multiBookmarks.deleteBookmark(name);
                multiSession.getSource().getMultiBookmarks().saveState(true);
            }
        } finally {
            multiManager.close();
        }
    }

    /**
     * Chat messages, ida (task T112): messages selected and unselected
     * through {@code BookmarkService} are found by the plain engine in the
     * bookmark file, and the {@code [Checked]} and
     * {@code [Chats with Selected Messages]} entries of the filter combo list
     * the items the plain engine filters list.
     */
    @Test
    @Order(5)
    void chatMessagesIdaRcpWritePlainEngineRead() throws Exception {
        List<ItemId> items = searchService.search("*", 0, 40);
        assumeTrue(items.size() >= 31, "the chat legs need 31 items");
        chatA = items.get(10);
        chatB = items.get(20);
        chatC = items.get(25);
        chatD = items.get(30);

        bookmarkService.setChatMessageSelected(chatA, "T112-m1", true);
        bookmarkService.setChatMessageSelected(chatA, "T112-m2", true);
        bookmarkService.setChatMessageSelected(chatB, "T112-m3", true);
        // selected then unselected: the chat keeps no selected message
        bookmarkService.setChatMessageSelected(chatC, "T112-m4", true);
        bookmarkService.setChatMessageSelected(chatC, "T112-m4", false);
        assertTrue(bookmarkService.isChatMessageSelected(chatA, "T112-m2"), "the RCP must read its own mark");
        assertFalse(bookmarkService.isChatMessageSelected(chatC, "T112-m4"), "the RCP must read its own unmark");
        assertFalse(bookmarkService.isChatMessageSelected(chatB, "T112-m1"), "a mark belongs to its chat");
        bookmarkService.flush();

        List<String> dump = runChild("chats", String.join(",", MSG_IDS), caseDir);
        assertTrue(dump.contains("CHATS_OK"), "plain engine chat dump must succeed: " + dump);
        assertEquals("CHAT|" + chatA.sourceId() + "|" + chatA.id() + "|T112-m1,T112-m2", findChat(dump, chatA),
                "the plain engine must read the messages the RCP selected");
        assertEquals("CHAT|" + chatB.sourceId() + "|" + chatB.id() + "|T112-m3", findChat(dump, chatB));
        assertNull(findChat(dump, chatC), "a chat whose messages were all unselected must not be listed");

        assertComboMatchesPlainEngine(filterState, filteredSearch, dump, List.of(chatA, chatB), List.of(chatC));
    }

    /**
     * Chat messages, volta (task T112): messages selected and unselected by
     * the plain engine as the Swing chat viewer does are read back through
     * {@code BookmarkService} and filtered by the
     * {@code [Chats with Selected Messages]} entry.
     */
    @Test
    @Order(6)
    void chatMessagesVoltaPlainEngineWriteRcpRead() throws Exception {
        assumeTrue(chatA != null, "the ida leg of the chat messages did not run");
        List<String> output = runChild("write-chats",
                mark(chatA, "T112-m1", false) + ";" + mark(chatA, "T112-v1", true) + ";"
                        + mark(chatD, "T112-v2", true),
                caseDir);
        assertTrue(output.contains("WRITE_CHATS_OK"), "plain engine chat writer must succeed: " + output);

        session.getSource().getMultiBookmarks().loadState();

        assertFalse(bookmarkService.isChatMessageSelected(chatA, "T112-m1"),
                "the RCP must read the message the plain engine unselected");
        assertTrue(bookmarkService.isChatMessageSelected(chatA, "T112-m2"), "the other message stays selected");
        assertTrue(bookmarkService.isChatMessageSelected(chatA, "T112-v1"),
                "the RCP must read the message the plain engine selected");
        assertTrue(bookmarkService.isChatMessageSelected(chatB, "T112-m3"));
        assertTrue(bookmarkService.isChatMessageSelected(chatD, "T112-v2"));
        assertFalse(bookmarkService.isChatMessageSelected(chatC, "T112-m4"));

        List<String> dump = runChild("chats", String.join(",", MSG_IDS), caseDir);
        assertEquals("CHAT|" + chatA.sourceId() + "|" + chatA.id() + "|T112-m2,T112-v1", findChat(dump, chatA));
        assertComboMatchesPlainEngine(filterState, filteredSearch, dump, List.of(chatA, chatB, chatD),
                List.of(chatC));
    }

    /**
     * Chat messages, multicase (task T112, with T158): messages selected in
     * items of both cases go each to the bookmark file of its own case, and the
     * {@code [Chats with Selected Messages]} entry lists both chats.
     */
    @Test
    @Order(7)
    void chatMessagesMulticase() throws Exception {
        String caseDir2 = System.getProperty("case.dir2");
        assumeTrue(caseDir2 != null && !caseDir2.isBlank(), "-Dcase.dir2 not set, skipping multicase chat leg");

        ICaseSessionManager multiManager = new CaseSessionService();
        multiManager.open(List.of(Path.of(caseDir), Path.of(caseDir2)));
        try {
            BookmarkService multiBookmarks = new BookmarkService(multiManager);
            ItemId[] chats = new ItemId[2];
            for (ItemId item : new SearchService(multiManager).search("*", 0, Integer.MAX_VALUE)) {
                // the twelfth item of each case
                if (chats[item.sourceId()] == null && item.id() >= 12) {
                    chats[item.sourceId()] = item;
                }
                if (chats[0] != null && chats[1] != null) {
                    break;
                }
            }
            assertTrue(chats[0] != null && chats[1] != null, "items of both cases");
            try {
                multiBookmarks.setChatMessageSelected(chats[0], "T112-mc0", true);
                multiBookmarks.setChatMessageSelected(chats[1], "T112-mc1", true);
                multiBookmarks.flush();

                List<String> both = runChild("chats", "T112-mc0,T112-mc1", caseDir, caseDir2);
                assertEquals("CHAT|0|" + chats[0].id() + "|T112-mc0", findChat(both, chats[0]),
                        "the plain engine must read the mark of the first case over the case set");
                assertEquals("CHAT|1|" + chats[1].id() + "|T112-mc1", findChat(both, chats[1]),
                        "the plain engine must read the mark of the second case over the case set");
                FilterStateService multiFilters = new FilterStateService(multiManager);
                assertComboMatchesPlainEngine(multiFilters, new SearchService(multiManager, multiFilters), both,
                        List.of(chats[0], chats[1]), List.of());

                List<String> second = runChild("chats", "T112-mc0,T112-mc1", caseDir2);
                assertEquals("CHAT|0|" + chats[1].id() + "|T112-mc1", findChat(second, new ItemId(0, chats[1].id())),
                        "the mark of the second case must be in its own bookmark file");
            } finally {
                multiBookmarks.setChatMessageSelected(chats[0], "T112-mc0", false);
                multiBookmarks.setChatMessageSelected(chats[1], "T112-mc1", false);
                multiBookmarks.flush();
            }
        } finally {
            multiManager.close();
        }
    }

    /**
     * The {@code [Checked]} and {@code [Chats with Selected Messages]} entries
     * of the filter combo, applied through {@code filters} over the empty
     * query, list the items and the counts of the plain engine filters in
     * {@code dump} ({@code FILTER_CHECKED} and {@code FILTER_CHATS}), the chats
     * {@code listed} among them and the chats {@code unlisted} not. The combo
     * slot is cleared at the end.
     */
    private static void assertComboMatchesPlainEngine(FilterStateService filters, SearchService filtered,
            List<String> dump, List<ItemId> listed, List<ItemId> unlisted) {
        try {
            assertComboEntries(filters, filtered, dump, listed, unlisted);
        } finally {
            ComboFilters.apply(filters, null);
        }
    }

    private static void assertComboEntries(FilterStateService filters, SearchService filtered, List<String> dump,
            List<ItemId> listed, List<ItemId> unlisted) {
        ComboFilters.apply(filters, ComboFilters.Entry.CHATS_WITH_SELECTED_MESSAGES);
        ResultSet chats = filtered.runSearch("");
        String[] plainChats = findPrefixed(dump, "FILTER_CHATS|").split("\\|");
        assertEquals(Integer.parseInt(plainChats[1]), chats.size(),
                "[Chats with Selected Messages] must count what filterChatsWithSelectedMessages counts");
        assertEquals(plainChats[2], Long.toString(BookmarkStateDump.membershipCrc(chats.result())),
                "[Chats with Selected Messages] must list what filterChatsWithSelectedMessages lists");
        Set<String> keys = keysOf(chats.result());
        for (ItemId chat : listed) {
            assertTrue(keys.contains(chat.sourceId() + ":" + chat.id()), chat + " must pass the chats entry");
        }
        for (ItemId chat : unlisted) {
            assertFalse(keys.contains(chat.sourceId() + ":" + chat.id()), chat + " must not pass the chats entry");
        }

        ComboFilters.apply(filters, ComboFilters.Entry.CHECKED);
        ResultSet checked = filtered.runSearch("");
        String[] plainChecked = findPrefixed(dump, "FILTER_CHECKED|").split("\\|");
        assertEquals(Integer.parseInt(plainChecked[1]), checked.size(),
                "[Checked] must count what filterChecked counts");
        assertEquals(plainChecked[2], Long.toString(BookmarkStateDump.membershipCrc(checked.result())),
                "[Checked] must list what filterChecked lists");
    }

    private static Set<String> keysOf(IMultiSearchResult result) {
        Set<String> keys = new HashSet<>();
        for (IItemId item : result.getIterator()) {
            keys.add(item.getSourceId() + ":" + item.getId());
        }
        return keys;
    }

    /** A {@code write-chats} entry. */
    private static String mark(ItemId chat, String msgId, boolean selected) {
        return chat.sourceId() + ":" + chat.id() + ":" + msgId + ":" + (selected ? "1" : "0");
    }

    /** The {@code CHAT} line of {@code chat} in a {@code chats} dump, or {@code null}. */
    private static String findChat(List<String> dump, ItemId chat) {
        String prefix = "CHAT|" + chat.sourceId() + "|" + chat.id() + "|";
        return dump.stream().filter(l -> l.startsWith(prefix)).findFirst().orElse(null);
    }

    private static String findPrefixed(List<String> dump, String prefix) {
        return dump.stream().filter(l -> l.startsWith(prefix)).findFirst()
                .orElseThrow(() -> new AssertionError("'" + prefix + "' missing in child dump: " + dump));
    }

    /** The items as an engine result, for {@link BookmarkStateDump#membershipCrc}. */
    private static IMultiSearchResult asResult(List<ItemId> items) {
        IItemId[] ids = new IItemId[items.size()];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = new iped.engine.data.ItemId(items.get(i).sourceId(), items.get(i).id());
        }
        return new MultiSearchResult(ids, new float[ids.length]);
    }

    private static Thread writer(CountDownLatch start, List<Throwable> failures, String name, List<ItemId> items) {
        return new Thread(() -> {
            try {
                start.await();
                int batch = 200;
                for (int i = 0; i < items.size(); i += batch) {
                    bookmarkService.addToBookmark(name, items.subList(i, Math.min(items.size(), i + batch)));
                }
            } catch (Throwable t) {
                synchronized (failures) {
                    failures.add(t);
                }
            }
        }, "t064-writer-" + name);
    }

    /** Canonical line the plain dump must produce for the "ida" bookmark. */
    private String expectedLine(String name) throws Exception {
        IMultiSearchResult members = membersOf(name);
        int checked = 0;
        for (IItemId member : members.getIterator()) {
            if (session.getSource().getMultiBookmarks().isChecked(member)) {
                checked++;
            }
        }
        return "BOOKMARK|" + name + "|" + session.getSource().getMultiBookmarks().getBookmarkCount(name) + "|"
                + Integer.toString(IDA_RGB, 16) + "|comentário com acentuação|" + checked + "|"
                + BookmarkStateDump.membershipCrc(members);
    }

    private IMultiSearchResult membersOf(String name) throws Exception {
        MultiSearchResult all = new IPEDSearcher(session.getSource(), "*").multiSearch();
        return session.getSource().getMultiBookmarks().filterBookmarks(all, java.util.Set.of(name));
    }

    private static String findLine(List<String> dump, String name) {
        return dump.stream().filter(l -> l.startsWith("BOOKMARK|" + name + "|")).findFirst()
                .orElseThrow(() -> new AssertionError("bookmark '" + name + "' missing in child dump: " + dump));
    }

    /** Launches {@link BookmarkStateDump} in a plain JVM with this JVM's classpath. */
    private static List<String> runChild(String... args) throws Exception {
        String javaBin = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").toLowerCase().contains("win") ? "java.exe" : "java").toString();
        List<String> cmd = new ArrayList<>(List.of(javaBin, "-Xmx2g",
                "-Djava.security.manager=allow",
                "-Dfile.encoding=UTF-8",
                "--add-opens=java.base/java.util=ALL-UNNAMED",
                "--add-opens=java.base/java.util.concurrent=ALL-UNNAMED",
                "--add-opens=java.base/java.lang=ALL-UNNAMED",
                "--add-opens=java.base/java.math=ALL-UNNAMED",
                "--add-opens=java.base/java.net=ALL-UNNAMED",
                "--add-opens=java.base/java.io=ALL-UNNAMED",
                "--add-opens=java.base/java.nio=ALL-UNNAMED",
                "--add-opens=java.base/java.text=ALL-UNNAMED",
                "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED",
                BookmarkStateDump.class.getName()));
        cmd.addAll(List.of(args));

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        // the class path goes in an argument file of the java launcher (T243):
        // it overflows the Windows command line (error=206), and once this JVM
        // has opened three cases it is longer than Linux takes for one argument
        // or environment string (E2BIG), so neither -cp nor CLASSPATH would do
        Process process = ChildClassPath.start(pb);
        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                lines.add(line);
            }
        }
        int exit = process.waitFor();
        assertEquals(0, exit, "child engine JVM failed (exit " + exit + "): " + String.join("\n", lines));
        return lines;
    }
}
