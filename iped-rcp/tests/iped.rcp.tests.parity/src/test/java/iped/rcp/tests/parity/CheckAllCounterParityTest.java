package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Path;
import java.util.BitSet;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IMultiBookmarks;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.engine.data.ItemId;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.bookmarks.CheckedCount;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionClosedException;
import iped.utils.LocalizedFormat;

/**
 * The counter and the actions of the "check/uncheck all" box of the search
 * bar (task T185, inventory TB-15), against the engine the Swing UI reads:
 * the text of the box ({@link CheckedCount#text()} through
 * {@link BookmarkService#checkedCount()}) is the text the legacy box shows,
 * {@code LocalizedFormat.format(getTotalChecked()) + " / " +
 * LocalizedFormat.format(appCase.getTotalItems())}
 * ({@code BookmarksController.java:97-98}), with the totals of every case of a
 * multicase; {@link BookmarkService#checkAll} checks exactly the items the
 * legacy {@code checkAll} marks ({@code AppListener.java:175}: in each case the
 * id of every document, {@code BitmapBookmarks.checkAll}), and
 * {@link BookmarkService#clearChecked} unchecks every one of them
 * ({@code AppListener.java:171}); a session that is no longer open is left as
 * it is.
 *
 * <p>
 * Two legs: the case of {@code -Dcase.dir} alone, and the multicase of
 * {@code -Dcase.dir} and {@code -Dcase.dir2} (skipped without it). Neither
 * reads the documents of the items nor goes through the lucene ids of the
 * multicase, so a multicase opened after the single-case sessions of this JVM
 * counts right (the gap of {@code MulticaseLuceneIdTest} is elsewhere). The
 * bookmark files the legs rewrite are put back byte for byte
 * ({@link CaseBookmarkFiles}).
 */
class CheckAllCounterParityTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(CheckAllCounterParityTest.class);

    @Test
    void theCounterAndCheckAllOfOneCaseAreTheOnesOfTheSwingUi() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the check-all counter");
        runLegs(List.of(Path.of(caseDir)));
    }

    @Test
    void theCounterAndCheckAllOfAMulticaseHoldTheTotalsOfEveryCase() throws Exception {
        String caseDir = System.getProperty("case.dir");
        String caseDir2 = System.getProperty("case.dir2");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the check-all counter");
        assumeTrue(caseDir2 != null && !caseDir2.isBlank(),
                "-Dcase.dir2 not set, skipping the multicase check-all counter");
        runLegs(List.of(Path.of(caseDir), Path.of(caseDir2)));
    }

    /**
     * Opens a session over {@code cases} and checks the counter before, after
     * an uncheck all, after a check all and after another uncheck all, then
     * that a closed session is left as it is.
     */
    private static void runLegs(List<Path> cases) throws Exception {
        CaseBookmarkFiles files = CaseBookmarkFiles.snapshot(cases);
        ICaseSessionManager manager = new CaseSessionService();
        try {
            CaseSession session = manager.open(cases);
            BookmarkService service = new BookmarkService(manager);
            IPEDMultiSource source = session.getSource();
            IMultiBookmarks marks = source.getMultiBookmarks();
            List<IPEDSource> atomics = source.getAtomicSources();
            assertEquals(cases.size(), atomics.size(), "the session must open every case");

            // the items of every case, as the engine sums them
            int total = 0;
            for (IPEDSource atomic : atomics) {
                assertTrue(atomic.getTotalItems() > 0, "case " + atomic.getSourceId() + " has no items");
                total += atomic.getTotalItems();
            }
            assertEquals(total, source.getTotalItems(), "the engine sums the items of every case");
            String before = assertCounter(service, source, "as opened");

            service.clearChecked(session);
            assertEquals(0, marks.getTotalChecked(), "uncheck all leaves no item checked");
            for (IPEDSource atomic : atomics) {
                assertEquals(0, atomic.getBookmarks().getTotalChecked(),
                        "uncheck all leaves no item of case " + atomic.getSourceId() + " checked");
            }
            String none = assertCounter(service, source, "after uncheck all");
            assertEquals(LocalizedFormat.format(0) + " / " + LocalizedFormat.format(total), none);

            service.checkAll(session);
            long legacyChecked = 0;
            for (int sourceId = 0; sourceId < atomics.size(); sourceId++) {
                BitSet ids = legacyCheckAll(atomics.get(sourceId));
                legacyChecked += ids.cardinality();
                assertEquals(ids.cardinality(), atomics.get(sourceId).getBookmarks().getTotalChecked(),
                        "check all checks the items of the legacy check all in case " + sourceId);
                for (int id = ids.nextSetBit(0); id >= 0; id = ids.nextSetBit(id + 1)) {
                    if (!marks.isChecked(new ItemId(sourceId, id))) {
                        throw new AssertionError("item " + id + " of case " + sourceId
                                + " is not checked after check all, and the legacy check all checks it");
                    }
                }
            }
            assertEquals(legacyChecked, marks.getTotalChecked(),
                    "check all checks exactly the items of the legacy check all");
            String all = assertCounter(service, source, "after check all");
            assertEquals(total, legacyChecked, "the legacy check all checks every item of the case");

            service.clearChecked(session);
            assertEquals(0, marks.getTotalChecked(), "uncheck all unchecks every item checked by check all");
            assertCounter(service, source, "after the second uncheck all");
            LOGGER.info("T185 TB-15 over {} case(s): the box showed '{}' as opened, '{}' after uncheck all and '{}'"
                    + " after check all, as the legacy box", cases.size(), before, none, all);

            // a session that is no longer open is left as it is
            manager.close();
            assertNull(service.checkedCount(), "no count without a case");
            assertThrows(SessionClosedException.class, () -> service.checkAll(session),
                    "check all of a closed session");
            assertThrows(SessionClosedException.class, () -> service.clearChecked(session),
                    "uncheck all of a closed session");
            assertEquals(0, marks.getTotalChecked(), "a closed session keeps its checked items as they were");
        } finally {
            manager.close();
            files.restore();
        }
    }

    /**
     * The counter of the box against the text of the legacy box, made from
     * the engine as {@code BookmarksController.updateUI} makes it.
     *
     * @return the text of the box
     */
    private static String assertCounter(BookmarkService service, IPEDMultiSource source, String when) {
        CheckedCount count = service.checkedCount();
        IMultiBookmarks marks = source.getMultiBookmarks();
        assertEquals(marks.getTotalChecked(), count.checked(), "checked items " + when);
        assertEquals(source.getTotalItems(), count.total(), "items of the case " + when);
        String legacy = LocalizedFormat.format(marks.getTotalChecked()) + " / "
                + LocalizedFormat.format(source.getTotalItems());
        assertEquals(legacy, count.text(), "the text of the box " + when);
        assertEquals(marks.getTotalChecked() > 0, count.anyChecked(), "the tick of the box " + when);
        return count.text();
    }

    /**
     * The items the legacy check all marks in one case
     * ({@code BitmapBookmarks.checkAll}): the id of every live document with
     * an id.
     */
    private static BitSet legacyCheckAll(IPEDSource atomic) {
        BitSet ids = new BitSet();
        atomic.getLuceneIdStream().forEach(luceneId -> ids.set(atomic.getId(luceneId)));
        return ids;
    }
}
