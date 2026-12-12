package iped.rcp.core.export;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.lucene.document.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IIPEDSource;
import iped.data.IItem;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.LuceneSearchResult;
import iped.engine.search.MultiSearchResult;
import iped.engine.task.carver.BaseCarveTask;
import iped.engine.task.index.IndexItem;
import iped.engine.util.Util;
import iped.rcp.core.i18n.ErrorSummary;
import iped.search.IMultiSearchResult;
import iped.utils.IOUtil;

/**
 * Exports the items under a node of the evidence tree keeping the folder
 * structure, into a folder or into a ZIP: "Export file tree", "Export checked
 * file tree" and "Export checked file tree to ZIP" of the results context menu
 * (the whole case) and of the evidence tree context menu (the selected node);
 * task T152, parity inventory EX-02. Toolkit-free, so the parity harness runs
 * the same code as the export job of the UI.
 *
 * <p>
 * A port of the legacy {@code iped.app.ui.ExportFileTree}:
 * <ul>
 * <li>the items are the base node and every item under it (the whole case for
 * the root, {@value #ROOT}), the active ones first (not subitems, not carved,
 * not deleted, not file fragments) and then the others, each group in the
 * order of the legacy search; "checked" keeps only the checked ones;</li>
 * <li>each item goes under the folder (or ZIP entry) of its parent, which is
 * exported first, as a folder, when the parent was not exported yet; the base
 * node goes into the target itself;</li>
 * <li>in a folder, a folder item or a parent reuses an existing folder of its
 * name (a file of that name gets a numbered folder name), a file gets a
 * numbered name when its name is taken, and both get the modification date of
 * the item; an item that fails is logged and the export goes on;</li>
 * <li>in a ZIP, an entry is named after the item ({@code /} replaced by
 * {@code -}, trimmed, {@code -} when empty), under the entry of its parent,
 * with {@code /} at the end for a folder or a parent, the length and the dates
 * of the item ({@link ItemZipExporter#fillZipDates}); a write error ends the
 * export with the legacy error message, and the MD5 of the file is the one
 * the legacy shows at the end.</li>
 * </ul>
 * The progress counts the items exported, parents exported for an item not
 * included. Differences (parity inventory DV-63): a canceled ZIP export has no
 * MD5, and the ZIP file is closed after a write error.
 */
public final class FileTreeExporter {

    /** Doc id of the root of the evidence tree: the whole case (legacy {@code TreeViewModel} root). */
    public static final int ROOT = -1;

    private static final Logger LOGGER = LoggerFactory.getLogger(FileTreeExporter.class);

    /**
     * What an export did.
     *
     * @param target   the folder or ZIP file written
     * @param exported items exported
     * @param total    items to export
     * @param md5      the MD5 of the ZIP file, upper case; {@code null} for a
     *                 folder, after a failure, after a cancel or when there was
     *                 nothing to export
     * @param failure  the error that ended a ZIP export, or {@code null}
     * @param canceled whether the export stopped on a cancel
     */
    public record Result(File target, int exported, int total, String md5, IOException failure, boolean canceled) {
    }

    private final IPEDMultiSource source;
    private final int baseDocId;
    private final boolean onlyChecked;
    private final boolean toZip;
    private final File baseDir;
    private final ExportProgress progress;

    /** Exported folder ({@link File}) or ZIP entry name ({@link String}) of each parent doc id. */
    private final Map<Integer, Object> parentCache = new HashMap<>();
    private final byte[] buffer = new byte[ItemZipExporter.BUFFER_SIZE];

    private ZipArchiveOutputStream zip;
    private MessageDigest md5;
    private IOException failure;
    private int total;
    private int exported;

    private FileTreeExporter(IPEDMultiSource source, int baseDocId, boolean onlyChecked, boolean toZip, File baseDir,
            ExportProgress progress) {
        this.source = source;
        this.baseDocId = baseDocId;
        this.onlyChecked = onlyChecked;
        this.toZip = toZip;
        this.baseDir = baseDir;
        this.progress = progress;
    }

    /**
     * Exports the tree under {@code baseDocId} ({@link #ROOT} for the whole
     * case) of {@code source} into the folder or ZIP file {@code target}; the
     * caller adds the {@code .zip} extension to the file it chose, as the
     * legacy chooser does ({@link ItemZipExporter#withZipExtension}), and, in
     * the triage mode, the {@code _MD5_<hash>} suffix to the name of the ZIP
     * written, with the MD5 of the result ({@link TriageMode#appendHashSuffix},
     * task T191), as the legacy {@code done} does before its MD5 window.
     */
    public static Result export(IPEDMultiSource source, int baseDocId, boolean onlyChecked, boolean toZip,
            File target, ExportProgress progress) {
        LOGGER.info("Exporting files to {}", target.getAbsolutePath()); //$NON-NLS-1$
        return new FileTreeExporter(source, baseDocId, onlyChecked, toZip, target, progress).run();
    }

    /**
     * The doc ids the export writes, in the legacy order: the active items
     * under the base, then the others ({@code ExportFileTree.getItemsToExport}).
     */
    public static List<Integer> itemsToExport(IPEDMultiSource source, int baseDocId, boolean onlyChecked) {
        List<Integer> docIds = new ArrayList<>();
        for (int docId : itemsToExport(source, baseDocId, onlyChecked, true)) {
            docIds.add(docId);
        }
        for (int docId : itemsToExport(source, baseDocId, onlyChecked, false)) {
            docIds.add(docId);
        }
        return docIds;
    }

    /**
     * The legacy query of the active ({@code allocated}) or of the other items
     * under the base; an error gives no item, as in the legacy export.
     */
    static int[] itemsToExport(IPEDMultiSource source, int baseDocId, boolean onlyChecked, boolean allocated) {
        try {
            String textQuery = "*:*"; //$NON-NLS-1$
            if (baseDocId != ROOT) {
                Document doc = source.getReader().document(baseDocId);
                String id = doc.get(IndexItem.ID);
                textQuery = IndexItem.PARENTIDs + ":" + id + " " + IndexItem.ID + ":" + id; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                String sourceUUID = doc.get(IndexItem.EVIDENCE_UUID);
                textQuery = IndexItem.EVIDENCE_UUID + ":" + sourceUUID + " && (" + textQuery + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            }
            String activeStr = IndexItem.SUBITEM + ":false && " + IndexItem.CARVED + ":false && " //$NON-NLS-1$ //$NON-NLS-2$
                    + IndexItem.DELETED + ":false -" + BaseCarveTask.FILE_FRAGMENT + ":true"; //$NON-NLS-1$ //$NON-NLS-2$
            if (allocated) {
                textQuery = "(" + textQuery + ") && (" + activeStr + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            } else {
                textQuery = "(" + textQuery + ") AND NOT (" + activeStr + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            }
            IMultiSearchResult result = new IPEDSearcher(source, textQuery).multiSearch();
            if (onlyChecked) {
                result = source.getMultiBookmarks().filterChecked(result);
            }
            LuceneSearchResult luceneResult = MultiSearchResult.get(result, source);
            return luceneResult.getLuceneIds();
        } catch (Exception e) {
            LOGGER.warn("Error listing the items of the file tree export", e); //$NON-NLS-1$
            return new int[0];
        }
    }

    private Result run() {
        List<Integer> docIds = itemsToExport(source, baseDocId, onlyChecked);
        total = docIds.size();
        progress.progress(0, total);
        boolean canceled = false;
        try {
            for (int docId : docIds) {
                exportItem(docId, false);
                if (progress.isCanceled()) {
                    canceled = true;
                    break;
                }
                if (failure != null) {
                    break;
                }
            }
        } catch (RuntimeException e) {
            // the legacy worker ended silently (the base item could not be read,
            // or the case was closed under the export): here it ends with the
            // error, whose message the dialog shows: the summary of the failure,
            // without exception class names, which only the log keeps (T147)
            LOGGER.error("Error exporting files to {}", baseDir, e); //$NON-NLS-1$
            failure = new IOException(ErrorSummary.of(e), e);
        } finally {
            if (zip != null) {
                if (failure != null) {
                    ItemZipExporter.closeQuietly(zip);
                } else {
                    try {
                        zip.close();
                    } catch (IOException e) {
                        LOGGER.error("Error closing {}", baseDir, e); //$NON-NLS-1$
                        failure = e;
                    }
                }
            }
        }
        String hash = null;
        if (zip != null && failure == null && !canceled) {
            hash = HexFormat.of().withUpperCase().formatHex(md5.digest());
            LOGGER.info("MD5 of {}: {}", baseDir.getAbsolutePath(), hash); //$NON-NLS-1$
        }
        return new Result(baseDir, exported, total, hash, failure, canceled);
    }

    /** Exports a doc, its parents first; returns its folder or entry name, {@code null} for none. */
    private Object exportItem(int docId, boolean isParent) {
        Object exportedItem = null;
        if (docId == baseDocId) {
            exportedItem = exportItem(docId, null, isParent);
            parentCache.put(docId, exportedItem);
        } else {
            try {
                Document doc = source.getReader().document(docId);
                int parentDocId = ROOT;
                String parentIdStr = doc.get(IndexItem.PARENTID);
                if (parentIdStr != null) {
                    int parentId = Integer.parseInt(parentIdStr);
                    IIPEDSource atomic = source.getAtomicSource(docId);
                    int baseLuceneId = source.getBaseLuceneId(atomic);
                    parentDocId = atomic.getLuceneId(parentId) + baseLuceneId;
                }
                Object exportedParent = parentCache.get(parentDocId);
                if (exportedParent == null) {
                    exportedParent = exportItem(parentDocId, true);
                    parentCache.put(parentDocId, exportedParent);
                }
                exportedItem = exportItem(docId, exportedParent, isParent);
            } catch (Exception e) {
                LOGGER.warn("Error exporting doc {}", docId, e); //$NON-NLS-1$
            }
        }
        return exportedItem;
    }

    /**
     * Exports one doc under the exported {@code parent} ({@code null}: the
     * target itself).
     */
    private Object exportItem(int docId, Object parent, boolean isParent) {
        if (docId == ROOT || failure != null) {
            return null;
        }
        if (toZip) {
            return exportItemToZip(docId, (String) parent, isParent);
        }
        File dst = null;
        IItem item = null;
        try {
            item = source.getItemByLuceneID(docId);
            String dstName = Util.getValidFilename(Util.getNameWithTrueExt(item));
            dst = new File(parent == null ? baseDir : (File) parent, dstName);
            if (item.isDir() || isParent) {
                if (!dst.isDirectory()) {
                    dst = existingOrNewDir(dst);
                    Files.createDirectories(dst.toPath());
                }
            } else {
                LOGGER.info("Exporting file {}", item.getPath()); //$NON-NLS-1$
                try (InputStream in = item.getBufferedInputStream()) {
                    dst = nonExistingFile(dst);
                    IOUtil.copyInputStreamToPath(in, dst.toPath());
                }
            }
            ItemFileExporter.setModified(dst, item);
        } catch (Exception e) {
            LOGGER.warn("Error exporting doc {} to {}", docId, dst, e); //$NON-NLS-1$
        } finally {
            if (item != null) {
                item.dispose();
            }
        }
        if (!isParent) {
            progress.progress(++exported, total);
        }
        return dst;
    }

    private String exportItemToZip(int docId, String parent, boolean isParent) {
        String dst = null;
        IItem item = null;
        try {
            if (zip == null) {
                md5 = ItemZipExporter.md5();
                zip = new ZipArchiveOutputStream(
                        new DigestOutputStream(new BufferedOutputStream(new FileOutputStream(baseDir)), md5));
            }
            item = source.getItemByLuceneID(docId);
            String dstName = item.getName().replace("/", "-").trim(); //$NON-NLS-1$ //$NON-NLS-2$
            if (dstName.isEmpty()) {
                dstName = "-"; //$NON-NLS-1$
            }
            dst = parent == null ? dstName : parent + dstName;
            if (item.isDir() || isParent) {
                dst += "/"; //$NON-NLS-1$
            }
            ZipArchiveEntry entry = new ZipArchiveEntry(dst);
            if (item.getLength() != null) {
                entry.setSize(item.getLength());
            }
            ItemZipExporter.fillZipDates(entry, item);
            zip.putArchiveEntry(entry);
            if (!item.isDir() && !isParent) {
                LOGGER.info("Exporting file {}", item.getPath()); //$NON-NLS-1$
                IOException writeError = ItemZipExporter.copy(item, zip, buffer, progress);
                if (writeError != null) {
                    failure = writeError;
                    return null;
                }
            }
            zip.closeArchiveEntry();
        } catch (IOException e) {
            LOGGER.error("Error exporting doc {} to {}", docId, baseDir, e); //$NON-NLS-1$
            failure = e;
        } finally {
            if (item != null) {
                item.dispose();
            }
        }
        if (!isParent) {
            progress.progress(++exported, total);
        }
        return dst;
    }

    /** {@code dst}, or a numbered name while a file (not a folder) has the name. */
    private static File existingOrNewDir(File dst) {
        int num = 1;
        String name = dst.getName();
        while (dst.exists() && !dst.isDirectory()) {
            dst = new File(dst.getParentFile(), Util.concat(name, num++));
        }
        return dst;
    }

    /** {@code dst}, or a numbered name while the name is taken. */
    private static File nonExistingFile(File dst) {
        int num = 1;
        String name = dst.getName();
        while (dst.exists()) {
            dst = new File(dst.getParentFile(), Util.concat(name, num++));
        }
        return dst;
    }
}
