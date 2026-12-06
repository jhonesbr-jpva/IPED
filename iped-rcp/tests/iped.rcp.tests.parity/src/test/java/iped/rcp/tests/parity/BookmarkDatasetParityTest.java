package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.Color;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.util.BytesRef;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.io.TempDir;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.engine.data.ItemId;
import iped.engine.lucene.DocValuesUtil;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.task.index.IndexItem;
import iped.properties.BasicProps;
import iped.rcp.core.bookmarks.BookmarkDuplicates;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;

/**
 * Task T153: the harness of the counts of the bookmark manager (inventory
 * BM-03): adding the <b>checked</b> items, with or without their duplicates,
 * to a bookmark gives the counts of the Swing manager on the same case; plus
 * the initial color of a new bookmark of the manager (BM-07) and the bookmark
 * files of "Load bookmarks" and "Save bookmarks" between the two UIs (BM-06).
 *
 * <p>
 * The oracle of the counts is the code of the legacy
 * {@code BookmarksManager} ({@code iped-app}), copied here without its Swing
 * dialog: {@link #legacyCheckedItems} is the "checked items" branch of
 * {@code getUniqueSelectedIds} ({@code BookmarksManager.java:530-554}) and
 * {@link #legacyIncludeDuplicates} is {@code includeDuplicates}
 * ({@code :317-424}) with its choice between the search of the hashes and the
 * pass over the documents ({@code includeDuplicatesUsingHash}). Both run over
 * the session of the RCP, whose source is the engine source of the legacy
 * ({@code App.appCase}). Each search of duplicates is covered: few items (the
 * search of the hashes; skipped when the case is too small for the legacy to
 * pick it, {@link BookmarkDuplicates#usesHashSearch}) and many items in index
 * order (the pass). The divergence DV-53 (the RCP reads the hashes of the pass
 * in index order) is shown on a reversed list, whose duplicates the RCP finds
 * as in index order; the legacy is not run on it: the doc values of Lucene only
 * move forward, and with the assertions of the tests on Lucene stops it.
 *
 * <p>
 * The bookmark files run through a plain engine JVM
 * ({@link BookmarkStateDump}), which loads and saves them as the Swing UI
 * does. The case is left as found: the bookmarks created here carry the
 * {@code T153} prefix and are deleted, the checked items are put back, and once
 * the session is closed the bookmark files of the case are put back byte for
 * byte ({@link CaseBookmarkFiles}). The color memory is a file of the test
 * ({@link BookmarkService#COLOR_MEMO_FILE_PROP}), never {@code ~/.iped}.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class BookmarkDatasetParityTest {

    private static final String PREFIX = "T153 ";
    private static final String COUNTS_NAME = PREFIX + "marcados e duplicatas";
    /** The name whose color the memory keeps, and the name of the new bookmark: the same but for the case. */
    private static final String REMEMBERED_NAME = PREFIX + "COR LEMBRADA";
    private static final String REMEMBERED_NEW_NAME = PREFIX + "cor lembrada";
    private static final String NEW_NAME = PREFIX + "cor nova àç";
    private static final String SAVED_NAME = PREFIX + "salvo pela RCP àçãé";
    private static final String LOADED_NAME = PREFIX + "salvo pelo Swing nãção";

    private static final int SAVED_RGB = 0x2B5E8C;
    private static final int LOADED_RGB = 0xA0522D;

    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(5);

    /** Items for the pass over the documents: far more than any search of hashes takes. */
    private static final int MANY = 1500;

    private static ICaseSessionManager manager;
    private static CaseSession session;
    private static IPEDMultiSource source;
    private static BookmarkService bookmarks;
    private static String caseDir;
    private static CaseBookmarkFiles caseBookmarks;
    private static List<IItemId> checkedBefore;
    private static HashGroups groups;

    @BeforeAll
    static void openCase() throws Exception {
        caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the bookmark dataset tests");
        manager = new CaseSessionService();
        session = manager.open(List.of(Path.of(caseDir)));
        // opening writes nothing; the tests below rewrite the bookmark files
        caseBookmarks = CaseBookmarkFiles.snapshot(session.getCasePaths());
        source = session.getSource();
        bookmarks = new BookmarkService(manager);
        for (String name : bookmarks.getBookmarkNames()) {
            assumeTrue(!name.startsWith(PREFIX), "the case already has a bookmark of the test: " + name);
        }
        checkedBefore = bookmarks.getCheckedItems();
        groups = HashGroups.of(source);
    }

    @AfterAll
    static void cleanup() throws Exception {
        if (session == null) {
            return;
        }
        try {
            try {
                for (String name : bookmarks.getBookmarkNames()) {
                    if (name.startsWith(PREFIX)) {
                        bookmarks.deleteBookmark(name);
                    }
                }
                restoreChecked();
                source.getMultiBookmarks().saveState(true);
            } finally {
                manager.close();
            }
        } finally {
            if (caseBookmarks != null) {
                caseBookmarks.restore();
            }
        }
    }

    /**
     * The "checked items" dataset is the one of the legacy manager: the same
     * items, in the same (index) order, each once.
     */
    @Test
    @Order(1)
    void theCheckedItemsAreTheOnesOfTheLegacyManager() throws Exception {
        List<IItemId> all = allItems();
        assumeTrue(all.size() > 100, "the case needs items");
        // a spread of items, checked out of index order
        List<IItemId> sample = new ArrayList<>();
        for (int i = all.size() - 1; i >= 0; i -= Math.max(1, all.size() / 300)) {
            sample.add(all.get(i));
        }
        source.getMultiBookmarks().clearChecked();
        bookmarks.setCheckedEngine(sample, true);

        List<IItemId> expected = legacyCheckedItems(source);
        assertEquals(sample.size(), expected.size(), "the legacy reads every checked item once");
        assertEquals(expected, bookmarks.getCheckedItems(), "the checked items and their order");
        assertEquals(sample.size(), bookmarks.getTotalChecked());
        restoreChecked();
    }

    /**
     * "Add duplicates" of few items: the search of the hashes of the legacy,
     * with the same duplicates in the same order; the items without a hash or
     * with the hash of empty data bring none.
     */
    @Test
    @Order(2)
    void theDuplicatesOfFewItemsAreTheOnesOfTheLegacySearchOfTheHashes() throws Exception {
        int maxDoc = source.getLeafReader().maxDoc();
        int most = 0;
        while (BookmarkDuplicates.usesHashSearch(most + 1, maxDoc)) {
            most++;
        }
        assumeTrue(most > 0, "the case is too small for the legacy to search the hashes (" + maxDoc + " documents)");
        assumeTrue(!groups.duplicated.isEmpty(), "the case has no duplicated hash");
        List<IItemId> items = new ArrayList<>();
        Iterator<int[]> duplicated = groups.duplicated.values().iterator();
        while (items.size() < most && duplicated.hasNext()) {
            items.add(source.getItemId(duplicated.next()[0]));
        }
        if (items.size() > 1 && groups.withoutHash >= 0) {
            items.set(items.size() - 1, source.getItemId(groups.withoutHash));
        }
        assertTrue(BookmarkDuplicates.usesHashSearch(items.size(), maxDoc), "the legacy searches the hashes");

        List<IItemId> rcp = new ArrayList<>(items);
        int added = BookmarkDuplicates.addDuplicates(source, rcp, BookmarkDuplicates.NO_PROGRESS);
        List<IItemId> legacy = new ArrayList<>(items);
        legacyIncludeDuplicates(source, legacy);
        assertTrue(added > 0, "the items have duplicates");
        assertEquals(legacy, rcp, "the duplicates of the search of the hashes and their order");
        assertEquals(added, rcp.size() - items.size());

        if (groups.emptyData >= 0) {
            List<IItemId> empty = new ArrayList<>(List.of(source.getItemId(groups.emptyData)));
            assertEquals(0, BookmarkDuplicates.addDuplicates(source, empty, BookmarkDuplicates.NO_PROGRESS),
                    "the hash of empty data brings no duplicates");
            List<IItemId> legacyEmpty = new ArrayList<>(List.of(source.getItemId(groups.emptyData)));
            legacyIncludeDuplicates(source, legacyEmpty);
            assertEquals(legacyEmpty, empty);
        }
    }

    /**
     * "Add duplicates" of many items: the pass over the documents of the
     * legacy, with the same duplicates in the same (index) order; out of index
     * order the RCP finds the same ones (DV-53).
     */
    @Test
    @Order(3)
    void theDuplicatesOfManyItemsAreTheOnesOfTheLegacyPass() throws Exception {
        assumeTrue(!groups.duplicated.isEmpty(), "the case has no duplicated hash");
        List<IItemId> items = manyItems();
        int maxDoc = source.getLeafReader().maxDoc();
        assertFalse(BookmarkDuplicates.usesHashSearch(items.size(), maxDoc), "the legacy passes over the documents");

        List<IItemId> rcp = new ArrayList<>(items);
        int added = BookmarkDuplicates.addDuplicates(source, rcp, BookmarkDuplicates.NO_PROGRESS);
        List<IItemId> legacy = new ArrayList<>(items);
        legacyIncludeDuplicates(source, legacy);
        assertTrue(added > 0, "the items have duplicates");
        assertEquals(legacy, rcp, "the duplicates of the pass and their order");

        // DV-53: the hashes are read in index order, whatever the order of the list
        List<IItemId> reversed = new ArrayList<>(items);
        Collections.reverse(reversed);
        int reversedAdded = BookmarkDuplicates.addDuplicates(source, reversed, BookmarkDuplicates.NO_PROGRESS);
        assertEquals(added, reversedAdded);
        assertEquals(rcp.subList(items.size(), rcp.size()), reversed.subList(items.size(), reversed.size()),
                "out of index order, the same duplicates");

        // a pass canceled halfway keeps the duplicates found until then, as the legacy
        List<IItemId> canceled = new ArrayList<>(items);
        long cancelAt = items.size() + source.getLuceneIdStream().count() / 2;
        long[] calls = new long[1];
        BookmarkDuplicates.Progress cancelHalfway = new BookmarkDuplicates.Progress() {
            @Override
            public boolean isCanceled() {
                return ++calls[0] > cancelAt;
            }

            @Override
            public void setIndeterminate() {
            }

            @Override
            public void setMaximum(long max) {
            }

            @Override
            public void setProgress(long done) {
            }
        };
        int partial = BookmarkDuplicates.addDuplicates(source, canceled, cancelHalfway);
        assertTrue(partial <= added, "a canceled pass finds no more duplicates");
        assertEquals(rcp.subList(0, items.size() + partial), canceled, "the duplicates found before the cancel");
    }

    /**
     * BM-03: adding the checked items, and their duplicates, to a bookmark and
     * removing them give the bookmark the counts of the legacy manager.
     */
    @Test
    @Order(4)
    void addingTheCheckedItemsAndTheirDuplicatesGivesTheCountsOfTheLegacy() throws Exception {
        assumeTrue(!groups.duplicated.isEmpty(), "the case has no duplicated hash");
        List<IItemId> items = manyItems();
        source.getMultiBookmarks().clearChecked();
        bookmarks.setCheckedEngine(items, true);
        bookmarks.createBookmark(COUNTS_NAME);

        // the checked items alone
        List<IItemId> checked = bookmarks.getCheckedItems();
        bookmarks.applyToBookmarks(checked, List.of(COUNTS_NAME), true);
        List<IItemId> legacy = legacyCheckedItems(source);
        assertEquals(new HashSet<>(legacy).size(), bookmarks.getBookmarkCount(COUNTS_NAME),
                "the count of the checked items");
        assertEquals(new HashSet<>(legacy), members(COUNTS_NAME));

        // and their duplicates
        List<IItemId> withDuplicates = bookmarks.getCheckedItems();
        bookmarks.addDuplicates(withDuplicates, BookmarkDuplicates.NO_PROGRESS);
        bookmarks.applyToBookmarks(withDuplicates, List.of(COUNTS_NAME), true);
        List<IItemId> legacyWithDuplicates = legacyCheckedItems(source);
        legacyIncludeDuplicates(source, legacyWithDuplicates);
        assertTrue(legacyWithDuplicates.size() > legacy.size(), "the checked items have duplicates");
        assertEquals(new HashSet<>(legacyWithDuplicates).size(), bookmarks.getBookmarkCount(COUNTS_NAME),
                "the count of the checked items and their duplicates");
        assertEquals(new HashSet<>(legacyWithDuplicates), members(COUNTS_NAME));

        // removing the checked items leaves the duplicates
        bookmarks.applyToBookmarks(bookmarks.getCheckedItems(), List.of(COUNTS_NAME), false);
        Set<IItemId> left = new HashSet<>(legacyWithDuplicates);
        left.removeAll(legacy);
        assertEquals(left, members(COUNTS_NAME));
        // a bookmark deleted meanwhile is not created again
        bookmarks.deleteBookmark(COUNTS_NAME);
        bookmarks.applyToBookmarks(items, List.of(COUNTS_NAME), true);
        assertFalse(bookmarks.getBookmarkNames().contains(COUNTS_NAME));
        restoreChecked();
    }

    /**
     * BM-07: "New" of the manager gives the bookmark the color the Swing
     * manager gives it for the same color memory and the colors the case
     * uses.
     */
    @Test
    @Order(5)
    void theNewBookmarkOfTheManagerGetsTheColorOfTheSwingManager(@TempDir Path tmp) throws Exception {
        Path home = Files.createDirectories(tmp.resolve("home"));
        Path memo = home.resolve(".iped").resolve("bkmclr.dat");
        String previous = System.getProperty(BookmarkService.COLOR_MEMO_FILE_PROP);
        System.setProperty(BookmarkService.COLOR_MEMO_FILE_PROP, memo.toString());
        try {
            // a remembered color, whatever the case of the name
            bookmarks.rememberColor(REMEMBERED_NAME, 0x123ABC);
            assertTrue(bookmarks.newBookmark(REMEMBERED_NEW_NAME));
            assertEquals(Optional.of(0x123ABC), bookmarks.getColor(REMEMBERED_NEW_NAME));
            assertFalse(bookmarks.newBookmark(REMEMBERED_NEW_NAME), "an existing bookmark is kept");

            // a name without memory: the legacy color for the colors the case uses now
            Set<Color> used = source.getMultiBookmarks().getUsedColors();
            String usedHex = used.stream().filter(c -> c != null)
                    .map(c -> String.format("%06X", c.getRGB() & 0xFFFFFF)).collect(Collectors.joining(","));
            Path scenarios = tmp.resolve("scenarios.txt");
            Files.write(scenarios, List.of(usedHex + "|" + NEW_NAME), StandardCharsets.UTF_8);
            List<String> legacy = ChildJvm.run(LegacyBookmarkColors.class, CHILD_TIMEOUT, "initial",
                    home.toString(), scenarios.toString()).stream().filter(l -> l.startsWith("INITIAL|")).toList();
            assertEquals(1, legacy.size(), "the legacy color: " + legacy);
            assertTrue(bookmarks.newBookmark(NEW_NAME));
            assertEquals(legacy.get(0).substring("INITIAL|".length()),
                    String.format("%06X", bookmarks.getColor(NEW_NAME).orElseThrow()));
        } finally {
            if (previous != null) {
                System.setProperty(BookmarkService.COLOR_MEMO_FILE_PROP, previous);
            } else {
                System.clearProperty(BookmarkService.COLOR_MEMO_FILE_PROP);
            }
            for (String name : List.of(REMEMBERED_NEW_NAME, NEW_NAME)) {
                if (bookmarks.getBookmarkNames().contains(name)) {
                    bookmarks.deleteBookmark(name);
                }
            }
        }
    }

    /** BM-06: a file of "Save bookmarks" of the RCP loads in the Swing UI. */
    @Test
    @Order(6)
    void aFileTheRcpSavesLoadsInTheSwingUi(@TempDir Path tmp) throws Exception {
        List<IItemId> all = allItems();
        List<IItemId> members = all.subList(0, Math.min(300, all.size()));
        bookmarks.createBookmark(SAVED_NAME);
        bookmarks.applyToBookmarks(members, List.of(SAVED_NAME), true);
        bookmarks.setColor(SAVED_NAME, SAVED_RGB);
        bookmarks.setComment(SAVED_NAME, "comentário àç");
        source.getMultiBookmarks().clearChecked();
        bookmarks.setCheckedEngine(members.subList(0, 7), true);
        File file = tmp.resolve("rcp" + iped.engine.data.Bookmarks.EXT).toFile();
        bookmarks.saveBookmarks(file);
        restoreChecked();

        List<String> dump = ChildJvm.run(BookmarkStateDump.class, CHILD_TIMEOUT, "load-dump", file.toString(),
                SAVED_NAME, caseDir);
        assertEquals("BOOKMARK|" + SAVED_NAME + "|" + members.size() + "|" + Integer.toString(SAVED_RGB, 16)
                + "|comentário àç|7|" + BookmarkStateDump.membershipCrc(new MultiSearchResult(
                        members.toArray(new IItemId[0]), new float[members.size()])),
                findLine(dump, SAVED_NAME), "the Swing UI loads the bookmark the RCP saved");
        bookmarks.deleteBookmark(SAVED_NAME);
    }

    /**
     * BM-06: a file of "Save bookmarks" of the Swing UI loads in the RCP,
     * which then has the bookmarks and the checked items of the file.
     */
    @Test
    @Order(7)
    void aFileTheSwingUiSavesLoadsInTheRcp(@TempDir Path tmp) throws Exception {
        // the child reads the bookmarks of the case from its files
        source.getMultiBookmarks().saveState(true);
        File file = tmp.resolve("swing" + iped.engine.data.Bookmarks.EXT).toFile();
        int count = 120;
        List<String> output = ChildJvm.run(BookmarkStateDump.class, CHILD_TIMEOUT, "save-file", file.toString(),
                LOADED_NAME, Integer.toString(LOADED_RGB), "comentário do Swing", Integer.toString(count), caseDir);
        assertTrue(output.contains("SAVE_FILE_OK"), "the Swing UI must save the file: " + output);
        assertFalse(bookmarks.getBookmarkNames().contains(LOADED_NAME), "the child saved nothing in the case");

        bookmarks.loadBookmarks(file);
        assertTrue(bookmarks.getBookmarkNames().contains(LOADED_NAME), "the RCP lists the loaded bookmark");
        assertEquals(count, bookmarks.getBookmarkCount(LOADED_NAME));
        assertEquals(Optional.of(LOADED_RGB), bookmarks.getColor(LOADED_NAME));
        assertEquals(Optional.of("comentário do Swing"), bookmarks.getComment(LOADED_NAME));
        // the checked items of the file: the ones of the case and the 10 the child checked
        for (IItemId item : checkedBefore) {
            assertTrue(source.getMultiBookmarks().isChecked(item), "checked in the file: " + item);
        }
        long checkedMembers = members(LOADED_NAME).stream().filter(source.getMultiBookmarks()::isChecked).count();
        assertTrue(checkedMembers >= 10, "the child checked 10 items of its bookmark: " + checkedMembers);
        int total = bookmarks.getTotalChecked();
        assertTrue(total >= Math.max(10, checkedBefore.size()) && total <= checkedBefore.size() + 10,
                "checked items after the load: " + total);
        assertEquals(total, bookmarks.getCheckedItems().size());

        // a file that is not a bookmark file: an error, and the bookmarks stay
        Path garbage = tmp.resolve("garbage" + iped.engine.data.Bookmarks.EXT);
        Files.write(garbage, "not a bookmark file".getBytes(StandardCharsets.UTF_8));
        boolean failed = false;
        try {
            bookmarks.loadBookmarks(garbage.toFile());
        } catch (IOException | ClassNotFoundException | RuntimeException e) {
            failed = true;
        }
        assertTrue(failed, "loading a file that is not a bookmark file fails");
        assertTrue(bookmarks.getBookmarkNames().contains(LOADED_NAME), "a failed load keeps the bookmarks");
        // the failed load leaves no handle open (the engine would: Util.readObject)
        Files.delete(garbage);
        bookmarks.deleteBookmark(LOADED_NAME);
    }

    // ------------------------------------------------------------------
    // legacy oracle: the code of iped.app.ui.BookmarksManager

    /**
     * The "checked items" branch of the legacy
     * {@code BookmarksManager.getUniqueSelectedIds} ({@code :533-547}).
     */
    private static ArrayList<IItemId> legacyCheckedItems(IPEDMultiSource appCase) {
        final ArrayList<IItemId> uniqueSelectedIds = new ArrayList<IItemId>();
        int sourceId = 0;
        for (IPEDSource source : appCase.getAtomicSources()) {
            BitSet ids = new BitSet();
            // we must add items in index order
            final int finalSourceId = sourceId;
            source.getLuceneIdStream().forEach(luceneId -> {
                int id = source.getId(luceneId);
                if (source.getBookmarks().isChecked(id) && !ids.get(id)) {
                    uniqueSelectedIds.add(new ItemId(finalSourceId, id));
                    ids.set(id);
                }
            });
            sourceId++;
        }
        return uniqueSelectedIds;
    }

    /** The legacy {@code getEmptyDataHashes} ({@code :296-302}). */
    private static List<String> legacyEmptyDataHashes() throws Exception {
        byte[] emptyData = new byte[0];
        HexFormat hex = HexFormat.of().withUpperCase();
        return Arrays.asList(hex.formatHex(MessageDigest.getInstance("MD5").digest(emptyData)),
                hex.formatHex(MessageDigest.getInstance("SHA-1").digest(emptyData)),
                hex.formatHex(MessageDigest.getInstance("SHA-256").digest(emptyData)));
    }

    /** The legacy {@code getEmptyDataHashOrd} ({@code :304-314}). */
    private static int legacyEmptyDataHashOrd(SortedDocValues sdv) throws Exception {
        List<String> emptyDataHashes = legacyEmptyDataHashes();
        int ord = sdv.lookupTerm(new BytesRef(emptyDataHashes.get(0)));
        if (ord < 0) {
            ord = sdv.lookupTerm(new BytesRef(emptyDataHashes.get(1)));
        }
        if (ord < 0) {
            ord = sdv.lookupTerm(new BytesRef(emptyDataHashes.get(2)));
        }
        return ord;
    }

    /** The legacy {@code includeDuplicatesUsingHash} ({@code :316-322}). */
    private static boolean legacyIncludeDuplicatesUsingHash(int countSelected, int countDocs) {
        return 2200L * countSelected / 1000 < 2600L * countDocs / 44_000_000;
    }

    /**
     * The legacy {@code includeDuplicates} ({@code :324-424}) without its
     * progress dialog, never canceled; its errors fail the test.
     */
    private static void legacyIncludeDuplicates(IPEDMultiSource ipedCase, List<IItemId> uniqueSelectedIds)
            throws Exception {
        LeafReader reader = ipedCase.getLeafReader();
        if (legacyIncludeDuplicatesUsingHash(uniqueSelectedIds.size(), reader.maxDoc())) {
            HashSet<String> hashes = new HashSet<>();
            HashSet<IItemId> selectedIdsSet = new HashSet<>();
            List<String> emptyDataHashes = legacyEmptyDataHashes();
            for (IItemId itemId : uniqueSelectedIds) {
                IItem item = ipedCase.getItemByItemId(itemId);
                if (item.getHash() != null && !item.getHash().isEmpty()
                        && !emptyDataHashes.contains(item.getHash())) {
                    hashes.add(item.getHash().toLowerCase());
                    selectedIdsSet.add(itemId);
                }
            }
            BooleanQuery.Builder query = new BooleanQuery.Builder();
            for (String hash : hashes) {
                query.add(new TermQuery(new Term(IndexItem.HASH, hash)), Occur.SHOULD);
            }
            MultiSearchResult result = new IPEDSearcher(ipedCase, query.build()).multiSearch();
            for (IItemId dupItem : result.getIterator()) {
                if (!selectedIdsSet.contains(dupItem)) {
                    uniqueSelectedIds.add(dupItem);
                }
            }
        } else {
            SortedDocValues sdv = reader.getSortedDocValues(BasicProps.HASH);
            int emptyDataHashOrd = legacyEmptyDataHashOrd(sdv);
            int emptyValueOrd = sdv.lookupTerm(new BytesRef(""));
            if (emptyValueOrd < 0) {
                emptyValueOrd = -1;
            }
            BitSet hashOrd = new BitSet(sdv.getValueCount());
            BitSet luceneIds = new BitSet(reader.maxDoc());
            for (IItemId item : uniqueSelectedIds) {
                int luceneId = ipedCase.getLuceneId(item);
                int ord = DocValuesUtil.getOrd(sdv, luceneId);
                if (ord > emptyValueOrd && ord != emptyDataHashOrd) {
                    hashOrd.set(ord);
                }
                luceneIds.set(luceneId);
            }
            // must reset docValues to call getOrd again
            sdv = reader.getSortedDocValues(BasicProps.HASH);
            Iterator<Integer> docIt = ipedCase.getLuceneIdStream().iterator();
            while (docIt.hasNext()) {
                int doc = docIt.next();
                int ord = DocValuesUtil.getOrd(sdv, doc);
                if (ord != -1 && hashOrd.get(ord) && !luceneIds.get(doc)) {
                    uniqueSelectedIds.add(ipedCase.getItemId(doc));
                }
            }
        }
    }

    // ------------------------------------------------------------------

    /**
     * The documents of the case by the ordinal of their hash: the hashes of
     * two or more items (not empty, not of empty data), an item without a hash
     * and an item with the hash of empty data ({@code -1} when none).
     */
    private record HashGroups(Map<Integer, int[]> duplicated, int withoutHash, int emptyData) {

        static HashGroups of(IPEDMultiSource source) throws Exception {
            SortedDocValues values = source.getLeafReader().getSortedDocValues(BasicProps.HASH);
            if (values == null) {
                return new HashGroups(Map.of(), -1, -1);
            }
            int emptyDataOrd = legacyEmptyDataHashOrd(values);
            int emptyValueOrd = values.lookupTerm(new BytesRef(""));
            Map<Integer, List<Integer>> byOrd = new LinkedHashMap<>();
            int withoutHash = -1;
            int emptyData = -1;
            for (Iterator<Integer> docs = source.getLuceneIdStream().iterator(); docs.hasNext();) {
                int doc = docs.next();
                int ord = DocValuesUtil.getOrd(values, doc);
                if (ord == -1) {
                    withoutHash = withoutHash < 0 ? doc : withoutHash;
                } else if (ord >= 0 && ord == emptyDataOrd) {
                    emptyData = emptyData < 0 ? doc : emptyData;
                } else if (ord != emptyValueOrd) {
                    byOrd.computeIfAbsent(ord, k -> new ArrayList<>()).add(doc);
                }
            }
            Map<Integer, int[]> duplicated = new LinkedHashMap<>();
            for (Map.Entry<Integer, List<Integer>> group : byOrd.entrySet()) {
                if (group.getValue().size() > 1) {
                    duplicated.put(group.getKey(), group.getValue().stream().mapToInt(Integer::intValue).toArray());
                }
            }
            return new HashGroups(duplicated, withoutHash, emptyData);
        }
    }

    /**
     * Many items in index order: the first item of up to {@link #MANY}
     * duplicated hashes, items without a hash and with the hash of empty data,
     * and items of unique hashes.
     */
    private static ArrayList<IItemId> manyItems() throws Exception {
        TreeSet<Integer> docs = new TreeSet<>();
        for (int[] group : groups.duplicated.values()) {
            if (docs.size() >= MANY) {
                break;
            }
            docs.add(group[0]);
        }
        if (groups.withoutHash >= 0) {
            docs.add(groups.withoutHash);
        }
        if (groups.emptyData >= 0) {
            docs.add(groups.emptyData);
        }
        for (Iterator<Integer> all = source.getLuceneIdStream().iterator(); all.hasNext() && docs.size() < 2 * MANY;) {
            docs.add(all.next());
        }
        ArrayList<IItemId> items = new ArrayList<>();
        for (int doc : docs) {
            items.add(source.getItemId(doc));
        }
        return items;
    }

    /** Every item of the case, in index order. */
    private static List<IItemId> allItems() {
        List<IItemId> items = new ArrayList<>();
        source.getLuceneIdStream().forEach(doc -> items.add(source.getItemId(doc)));
        return items;
    }

    private static Set<IItemId> members(String name) throws Exception {
        MultiSearchResult all = new IPEDSearcher(source, "*").multiSearch();
        Set<IItemId> members = new HashSet<>();
        for (IItemId item : source.getMultiBookmarks().filterBookmarks(all, Set.of(name)).getIterator()) {
            members.add(item);
        }
        return members;
    }

    /** Puts back the checked items of the case as the test found them. */
    private static void restoreChecked() {
        source.getMultiBookmarks().clearChecked();
        bookmarks.setCheckedEngine(checkedBefore, true);
    }

    private static String findLine(List<String> dump, String name) {
        return dump.stream().filter(l -> l.startsWith("BOOKMARK|" + name + "|")).findFirst()
                .orElseThrow(() -> new AssertionError("bookmark '" + name + "' missing in child dump: " + dump));
    }
}
