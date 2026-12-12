package iped.rcp.core.export;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.attribute.FileTime;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;

import org.apache.commons.compress.archivers.zip.X000A_NTFS;
import org.apache.commons.compress.archivers.zip.X5455_ExtendedTimestamp;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.engine.data.IPEDMultiSource;
import iped.rcp.api.ItemId;

/**
 * Writes case items into a ZIP file: "Export items ▸ Checked items to ZIP" of
 * the results context menu (task T152, parity inventory EX-07). Toolkit-free,
 * so the parity harness runs the same code as the export job of the UI.
 *
 * <p>
 * A port of the legacy {@code iped.app.ui.ExportFilesToZip}: the file gets
 * the {@code .zip} extension when it lacks one; the entries go into folders
 * {@code 1/}, {@code 2/}, ... of {@value #MAX_FILES_PER_FOLDER} items each,
 * every folder an entry of its own written before its first item; an entry is
 * named {@code <folder>/<item name>}, as the item names itself (no extension
 * added, no number for a repeated name), carries the dates of the item
 * ({@link #fillZipDates}) and its length, and holds the content of the item
 * (a read error leaves the entry with what was read, as in the legacy
 * export); a write error ends the export with the legacy error message. The
 * MD5 of the written file is the one the legacy shows at the end
 * ({@code HashDialog}), in upper case. In the triage mode the caller then
 * renames the file with that MD5, as the legacy {@code done} does
 * ({@link TriageMode#appendHashSuffix}, task T191).
 *
 * <p>
 * Differences (parity inventory DV-63): a canceled export has no MD5 (the
 * legacy shows the MD5 of the part written until the cancel), and the file is
 * closed after a write error (the legacy left it open), and also after an
 * unchecked failure, such as the source closed under the export when the case
 * is closed or switched, which the RCP allows while the export runs.
 */
public final class ItemZipExporter {

    /** Items per folder of the ZIP. */
    public static final int MAX_FILES_PER_FOLDER = 1000;

    /** Copy buffer of the legacy export. */
    static final int BUFFER_SIZE = 8 * 1024 * 1024;

    private static final String ZIP_EXTENSION = ".zip"; //$NON-NLS-1$

    private static final Logger LOGGER = LoggerFactory.getLogger(ItemZipExporter.class);

    private ItemZipExporter() {
    }

    /**
     * What an export did.
     *
     * @param file     the ZIP file written
     * @param exported items written
     * @param md5      the MD5 of the file, upper case; {@code null} after a
     *                 failure or a cancel
     * @param failure  the error that ended the export, or {@code null}
     * @param canceled whether the export stopped on a cancel
     */
    public record Result(File file, int exported, String md5, IOException failure, boolean canceled) {
    }

    /** {@code file} with the {@code .zip} extension the legacy export adds when missing. */
    public static File withZipExtension(File file) {
        if (file.getName().toLowerCase(Locale.ROOT).endsWith(ZIP_EXTENSION)) {
            return file;
        }
        return new File(file.getAbsolutePath() + ZIP_EXTENSION);
    }

    /** Writes {@code items} of {@code source} into the ZIP {@code file}. */
    public static Result export(IPEDMultiSource source, List<ItemId> items, File file, ExportProgress progress) {
        Objects.requireNonNull(source, "source");
        return export(id -> source.getItemByItemId(new iped.engine.data.ItemId(id.sourceId(), id.id())), items, file,
                progress);
    }

    /**
     * {@link #export(IPEDMultiSource, List, File, ExportProgress)} over any
     * item lookup ({@code null} for an unknown id, which is skipped).
     */
    static Result export(Function<ItemId, IItem> lookup, List<ItemId> items, File file, ExportProgress progress) {
        File zip = withZipExtension(file);
        LOGGER.info("Exporting files to {}", zip.getAbsolutePath()); //$NON-NLS-1$
        MessageDigest md5 = md5();
        byte[] buffer = new byte[BUFFER_SIZE];
        int exported = 0;
        int folder = 0;
        boolean canceled = false;
        ZipArchiveOutputStream zos = null;
        try {
            zos = new ZipArchiveOutputStream(
                    new DigestOutputStream(new BufferedOutputStream(new FileOutputStream(zip)), md5));
            for (ItemId itemId : items) {
                IItem item = lookup.apply(itemId);
                if (item == null) {
                    // looked up before the folder entry: a skipped item opens no folder
                    LOGGER.warn("Item {} not found, not exported", itemId); //$NON-NLS-1$
                    continue;
                }
                if (exported % MAX_FILES_PER_FOLDER == 0) {
                    folder++;
                    zos.putArchiveEntry(new ZipArchiveEntry(folder + "/")); //$NON-NLS-1$
                    zos.closeArchiveEntry();
                }
                try {
                    ZipArchiveEntry entry = new ZipArchiveEntry(folder + "/" + item.getName()); //$NON-NLS-1$
                    fillZipDates(entry, item);
                    if (item.getLength() != null) {
                        entry.setSize(item.getLength());
                    }
                    zos.putArchiveEntry(entry);
                    LOGGER.info("Exporting file {}", item.getPath()); //$NON-NLS-1$
                    IOException writeError = copy(item, zos, buffer, progress);
                    if (writeError != null) {
                        closeQuietly(zos);
                        return new Result(zip, exported, null, writeError, false);
                    }
                    zos.closeArchiveEntry();
                } finally {
                    item.dispose();
                }
                progress.progress(++exported, items.size());
                if (progress.isCanceled()) {
                    canceled = true;
                    break;
                }
            }
            zos.close();
        } catch (IOException e) {
            LOGGER.error("Error exporting files to {}", zip, e); //$NON-NLS-1$
            closeQuietly(zos);
            return new Result(zip, exported, null, e, false);
        } catch (RuntimeException | Error e) {
            // a source closed under the export (the case closed or switched),
            // or any other unchecked failure: the caller reports it, and the
            // file must not stay open (on Windows it could not be deleted)
            closeQuietly(zos);
            throw e;
        }
        if (canceled) {
            return new Result(zip, exported, null, null, true);
        }
        String hash = HexFormat.of().withUpperCase().formatHex(md5.digest());
        LOGGER.info("MD5 of {}: {}", zip.getAbsolutePath(), hash); //$NON-NLS-1$
        return new Result(zip, exported, hash, null, false);
    }

    /**
     * Copies the content of {@code item} into the open entry, as the legacy
     * loop does: a cancel stops the copy (the entry keeps what was written), a
     * read error is logged and leaves the entry with what was read.
     *
     * @return the write error, which ends the export, or {@code null}
     */
    static IOException copy(IItem item, OutputStream zos, byte[] buffer, ExportProgress progress) {
        try (InputStream in = item.getBufferedInputStream()) {
            int len;
            while ((len = in.read(buffer)) != -1 && !progress.isCanceled()) {
                try {
                    zos.write(buffer, 0, len);
                } catch (IOException e) {
                    LOGGER.error("Error writing item {} to the ZIP", item.getPath(), e); //$NON-NLS-1$
                    return e;
                }
            }
        } catch (IOException e) {
            LOGGER.warn("Error reading item {}", item.getPath(), e); //$NON-NLS-1$
        }
        return null;
    }

    /**
     * The dates of {@code item} on a ZIP entry: a port of the legacy
     * {@code ExportFilesToZip.fillZipDates}, which also writes them into the
     * extended timestamp ({@code 0x5455}) and NTFS ({@code 0x000A}) extra
     * fields. An error is logged and leaves the entry as it is.
     */
    public static void fillZipDates(ZipArchiveEntry entry, IItem item) {
        try {
            X5455_ExtendedTimestamp extendedDates = new X5455_ExtendedTimestamp();
            X000A_NTFS ntfsDates = new X000A_NTFS();

            if (item.getAccessDate() != null) {
                entry.setLastAccessTime(FileTime.fromMillis(item.getAccessDate().getTime()));
                extendedDates.setAccessJavaTime(item.getAccessDate());
                extendedDates.setFlags(X5455_ExtendedTimestamp.ACCESS_TIME_BIT);
                ntfsDates.setAccessJavaTime(item.getAccessDate());
            }

            if (item.getCreationDate() != null) {
                entry.setCreationTime(FileTime.fromMillis(item.getCreationDate().getTime()));
                extendedDates.setCreateJavaTime(item.getCreationDate());
                extendedDates.setFlags(X5455_ExtendedTimestamp.CREATE_TIME_BIT);
                ntfsDates.setCreateJavaTime(item.getCreationDate());
            }

            if (item.getModDate() != null) {
                entry.setTime(item.getModDate().getTime());
                entry.setLastModifiedTime(FileTime.fromMillis(item.getModDate().getTime()));
                extendedDates.setModifyJavaTime(item.getModDate());
                extendedDates.setFlags(X5455_ExtendedTimestamp.MODIFY_TIME_BIT);
                ntfsDates.setModifyJavaTime(item.getModDate());
            }

            entry.addExtraField(extendedDates);
            entry.addExtraField(ntfsDates);

        } catch (Exception e) {
            LOGGER.error("Error exporting Dates of item {} to ZIP package: {}", item.getPath(), e.toString()); //$NON-NLS-1$
        }
    }

    static MessageDigest md5() {
        try {
            return MessageDigest.getInstance("MD5"); //$NON-NLS-1$
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 is a required algorithm of every JVM", e); //$NON-NLS-1$
        }
    }

    static void closeQuietly(OutputStream out) {
        if (out == null) {
            return;
        }
        try {
            out.close();
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Error closing the ZIP after a failure", e); //$NON-NLS-1$
        }
    }
}
