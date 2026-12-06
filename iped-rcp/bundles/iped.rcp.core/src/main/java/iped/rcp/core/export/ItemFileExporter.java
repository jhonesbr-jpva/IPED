package iped.rcp.core.export;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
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
 * Copies the content of case items into a folder: "Export items ▸
 * Highlighted items" and "Checked items" of the results context menu (tasks
 * T022 and T152, parity inventory EX-01, EX-07 and EX-10), with the fast copy
 * of the legacy UI since task T115 (EX-06). Toolkit-free, so the parity
 * harness runs the same code as the export job of the UI.
 *
 * <p>
 * A port of the legacy {@code iped.app.ui.CopyFiles.doInBackground}:
 * <ul>
 * <li>the first {@value #MAX_FILES_PER_SUBDIR} items go into the target folder
 * itself, each next {@value #MAX_FILES_PER_SUBDIR} into a numbered subfolder
 * ({@code 1}, {@code 2}, ...; a number whose name is taken is skipped);</li>
 * <li>the file name is the item name with its true extension, made valid for
 * the file system ({@code Util.getValidFilename(Util.getNameWithTrueExt(item))}),
 * and a name already taken gets a number ({@code Util.concat});</li>
 * <li>every item is copied, folders included (their content as the case
 * gives it), with {@link IOUtil#copyInputStreamToPath}, the NIO channel copy
 * with a direct 1 MiB buffer reused per thread of upstream #3064/#3065;</li>
 * <li>the copy gets the modification date of the item
 * ({@code File.setLastModified}), when the item has one;</li>
 * <li>the first item that fails ends the export, with the error the legacy
 * export shows ({@link Result#failure()}).</li>
 * </ul>
 * One difference, for a defect of the legacy loop: a numbered subfolder that
 * cannot be created ends the export with an error, where the legacy loop
 * tried the next number forever (parity inventory DV-63).
 */
public final class ItemFileExporter {

    /** Files in the target folder and in each numbered subfolder. */
    public static final int MAX_FILES_PER_SUBDIR = 1000;

    private static final Logger LOGGER = LoggerFactory.getLogger(ItemFileExporter.class);

    private ItemFileExporter() {
    }

    /**
     * What an export did.
     *
     * @param exported items written (the progress of the legacy export)
     * @param failure  the error that ended the export, or {@code null}
     * @param canceled whether the export stopped on a cancel
     */
    public record Result(int exported, IOException failure, boolean canceled) {
    }

    /**
     * Copies {@code items} of {@code source} into {@code dir}, creating it
     * when missing.
     */
    public static Result export(IPEDMultiSource source, List<ItemId> items, File dir, ExportProgress progress) {
        Objects.requireNonNull(source, "source");
        return export(id -> source.getItemByItemId(new iped.engine.data.ItemId(id.sourceId(), id.id())), items, dir,
                progress);
    }

    /**
     * {@link #export(IPEDMultiSource, List, File, ExportProgress)} over any
     * item lookup ({@code null} for an unknown id, which is skipped).
     */
    static Result export(Function<ItemId, IItem> lookup, List<ItemId> items, File dir, ExportProgress progress) {
        LOGGER.info("Exporting files to {}", dir.getAbsolutePath()); //$NON-NLS-1$
        dir.mkdirs();
        File subdir = dir;
        int exported = 0;
        int subdirCount = 1;
        for (ItemId itemId : items) {
            try {
                if (exported % MAX_FILES_PER_SUBDIR == 0 && exported > 0) {
                    subdir = new File(dir, Integer.toString(subdirCount++));
                    while (!subdir.mkdir()) {
                        if (!subdir.exists()) {
                            // the legacy loop tried the next number forever
                            throw new IOException("Could not create the export folder " + subdir); //$NON-NLS-1$
                        }
                        subdir = new File(dir, Integer.toString(subdirCount++));
                    }
                }
                IItem item = lookup.apply(itemId);
                if (item == null) {
                    LOGGER.warn("Item {} not found, not exported", itemId); //$NON-NLS-1$
                    continue;
                }
                try {
                    String name = Util.getValidFilename(Util.getNameWithTrueExt(item));
                    try (InputStream in = item.getBufferedInputStream()) {
                        File target = uniqueTarget(subdir, name);
                        LOGGER.info("Exporting file {}", item.getPath()); //$NON-NLS-1$
                        IOUtil.copyInputStreamToPath(in, target.toPath());
                        setModified(target, item);
                    }
                } finally {
                    item.dispose();
                }
            } catch (IOException e) {
                LOGGER.error("Error exporting files to {}", dir, e); //$NON-NLS-1$
                return new Result(exported, e, false);
            }
            progress.progress(++exported, items.size());
            if (progress.isCanceled()) {
                return new Result(exported, null, true);
            }
        }
        return new Result(exported, null, false);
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
        setModified(target, item);
    }

    /** The modification date of the item on {@code target}, when it has one (legacy {@code CopyFiles}). */
    static void setModified(File target, IItem item) {
        Date modified = item.getModDate();
        if (modified != null && !target.setLastModified(modified.getTime())) {
            LOGGER.debug("Could not set the modification date of {}", target); //$NON-NLS-1$
        }
    }

    /** {@code name} in {@code dir}, numbered like the legacy export when the name is taken. */
    static File uniqueTarget(File dir, String name) {
        File target = new File(dir, name);
        int num = 1;
        while (target.exists()) {
            target = new File(dir, Util.concat(name, num++));
        }
        return target;
    }
}
