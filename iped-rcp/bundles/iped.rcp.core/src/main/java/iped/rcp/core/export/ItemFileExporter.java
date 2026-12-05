package iped.rcp.core.export;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.engine.data.IPEDMultiSource;
import iped.engine.util.Util;
import iped.rcp.api.ItemId;
import iped.utils.IOUtil;

/**
 * Copies the content of case items into a folder: the file export of the
 * results table (task T022, FR-015), with the fast copy of the legacy UI since
 * task T115 (parity inventory EX-06). Toolkit-free, so the parity harness runs
 * the same code as the export job of the UI.
 *
 * <p>
 * Legacy parity ({@code iped.app.ui.CopyFiles}):
 * <ul>
 * <li>the file name is the item name with its true extension, made valid for
 * the file system ({@code Util.getValidFilename(Util.getNameWithTrueExt(item))}),
 * and a name already taken gets a number ({@code Util.concat});</li>
 * <li>the content is copied with {@link IOUtil#copyInputStreamToPath}, the NIO
 * channel copy with a direct 1 MiB buffer reused per thread of upstream
 * #3064/#3065;</li>
 * <li>the copy gets the modification date of the item
 * ({@code File.setLastModified}), when the item has one;</li>
 * <li>more than 1000 items are spread over numbered subfolders of 1000
 * files.</li>
 * </ul>
 * Kept from the RCP export of task T022, and still different from the legacy
 * one (export parity is task T152, inventory EX-01): with more than 1000
 * items every file goes into a numbered subfolder (the legacy code writes the
 * first 1000 into the target folder itself and the next ones into the
 * subfolders); folders are skipped; an item that fails to copy is logged and
 * the export goes on (the legacy code stops at the first failure).
 */
public final class ItemFileExporter {

    /** Files per subfolder when the export has more items than this. */
    public static final int MAX_FILES_PER_SUBDIR = 1000;

    private static final Logger LOGGER = LoggerFactory.getLogger(ItemFileExporter.class);

    private ItemFileExporter() {
    }

    /**
     * Progress of an export. Both methods are called on the exporting thread,
     * once per item.
     */
    public interface Progress {

        /** No cancellation, no progress report. */
        Progress NONE = new Progress() {
            @Override
            public boolean isCanceled() {
                return false;
            }

            @Override
            public void worked() {
                // nothing to report
            }
        };

        /** @return true to stop before the next item */
        boolean isCanceled();

        /** One more item handled (copied, skipped or failed). */
        void worked();
    }

    /**
     * What an export did.
     *
     * @param copied   files written
     * @param skipped  items without content to copy (folders, unknown ids)
     * @param failed   items whose copy failed (logged)
     * @param canceled whether the export stopped before the last item
     */
    public record Result(int copied, int skipped, int failed, boolean canceled) {
    }

    /**
     * Copies {@code items} of {@code source} into {@code dir}, creating it
     * when missing.
     *
     * @throws IOException when {@code dir} or a subfolder cannot be created
     */
    public static Result export(IPEDMultiSource source, List<ItemId> items, File dir, Progress progress)
            throws IOException {
        Objects.requireNonNull(source, "source");
        return export(id -> source.getItemByItemId(new iped.engine.data.ItemId(id.sourceId(), id.id())), items, dir,
                progress);
    }

    /**
     * {@link #export(IPEDMultiSource, List, File, Progress)} over any item
     * lookup ({@code null} for an unknown id).
     */
    static Result export(Function<ItemId, IItem> lookup, List<ItemId> items, File dir, Progress progress)
            throws IOException {
        Files.createDirectories(dir.toPath());
        File subdir = dir;
        int handled = 0;
        int subdirCount = 1;
        int copied = 0;
        int skipped = 0;
        int failed = 0;
        for (ItemId itemId : items) {
            if (progress.isCanceled()) {
                return new Result(copied, skipped, failed, true);
            }
            if (items.size() > MAX_FILES_PER_SUBDIR && handled % MAX_FILES_PER_SUBDIR == 0) {
                // the next free number, like the legacy export; a name that exists (folder or file)
                // is skipped, but a folder that cannot be created ends the export instead of
                // trying the next number forever, as the legacy loop did
                subdir = new File(dir, Integer.toString(subdirCount++));
                while (!subdir.mkdir()) {
                    if (!subdir.exists()) {
                        throw new IOException("Could not create the export folder " + subdir);
                    }
                    subdir = new File(dir, Integer.toString(subdirCount++));
                }
            }
            IItem item = lookup.apply(itemId);
            if (item == null || item.isDir()) {
                skipped++;
            } else {
                try {
                    copyFile(item, uniqueTarget(subdir, Util.getValidFilename(Util.getNameWithTrueExt(item))));
                    copied++;
                } catch (IOException e) {
                    failed++;
                    LOGGER.warn("Error exporting item {}", item.getPath(), e);
                } finally {
                    item.dispose();
                }
            }
            handled++;
            progress.worked();
        }
        return new Result(copied, skipped, failed, false);
    }

    /**
     * Writes the content of {@code item} to {@code target} (created or
     * replaced) with the fast copy of the legacy export, then gives the file
     * the modification date of the item, when it has one.
     */
    public static void copyFile(IItem item, File target) throws IOException {
        try (InputStream in = item.getBufferedInputStream()) {
            IOUtil.copyInputStreamToPath(in, target.toPath());
        }
        Date modified = item.getModDate();
        if (modified != null && !target.setLastModified(modified.getTime())) {
            LOGGER.debug("Could not set the modification date of {}", target);
        }
    }

    /** {@code name} in {@code dir}, numbered like the legacy export when the name is taken. */
    private static File uniqueTarget(File dir, String name) {
        File target = new File(dir, name);
        int num = 1;
        while (target.exists()) {
            target = new File(dir, Util.concat(name, num++));
        }
        return target;
    }
}
