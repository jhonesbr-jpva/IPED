package iped.rcp.core.export;

import java.util.ArrayList;
import java.util.List;

import iped.data.IMultiBookmarks;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.rcp.api.ItemId;

/**
 * The items each export of the results context menu writes (task T152,
 * parity inventory EX-01, EX-07 and EX-08), in the order of the legacy
 * {@code MenuListener}. The checked state is the one of the bookmarks of the
 * session ({@link IMultiBookmarks#isChecked}), the one the results views
 * show; the legacy file exports read the state of each atomic source, which a
 * "Load bookmarks" leaves behind (parity inventory DV-53 and DV-63).
 */
public final class ExportItemSets {

    private ExportItemSets() {
    }

    /**
     * The checked items for the file and ZIP exports ("Export items ▸ Checked
     * items" and "... to ZIP"): source by source, by ascending item id (the
     * legacy loop from id 0 to the last id of each atomic source,
     * {@code MenuListener.java:299-331}).
     */
    public static List<ItemId> checkedByIdOrder(IPEDMultiSource source) {
        IMultiBookmarks marks = source.getMultiBookmarks();
        List<ItemId> checked = new ArrayList<>();
        for (IPEDSource atomic : source.getAtomicSources()) {
            int sourceId = atomic.getSourceId();
            for (int id = 0; id <= atomic.getLastId(); id++) {
                if (marks.isChecked(new iped.engine.data.ItemId(sourceId, id))) {
                    checked.add(new ItemId(sourceId, id));
                }
            }
        }
        return checked;
    }

    /**
     * The documents of the checked items for the properties export ("Export
     * checked items properties"): every live document of the case in index
     * order whose item is checked (the legacy {@code getLuceneIdStream} pass,
     * {@code MenuListener.java:277-283}).
     */
    public static List<Integer> checkedLuceneIds(IPEDMultiSource source) {
        IMultiBookmarks marks = source.getMultiBookmarks();
        List<Integer> docIds = new ArrayList<>();
        source.getLuceneIdStream().forEach(docId -> {
            if (marks.isChecked(source.getItemId(docId))) {
                docIds.add(docId);
            }
        });
        return docIds;
    }

    /**
     * The documents of {@code items}, in their order, for the properties
     * export of the highlighted items ({@code MenuListener.java:255-260}).
     */
    public static List<Integer> luceneIds(IPEDMultiSource source, List<ItemId> items) {
        List<Integer> docIds = new ArrayList<>(items.size());
        for (ItemId item : items) {
            docIds.add(source.getLuceneId(new iped.engine.data.ItemId(item.sourceId(), item.id())));
        }
        return docIds;
    }
}
