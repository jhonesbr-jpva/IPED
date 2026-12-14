package iped.rcp.viewers.mail;

import java.io.File;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.io.IStreamSource;
import iped.utils.FileContentSource;

/**
 * What the generators of the mail viewers make for one message (task T135):
 * the page, in UTF-8, and its parts by index — the attachments the legacy
 * viewers kept in temporary files, which the page shows through the URLs of
 * the {@code PartLinker} and opens by index — and the temporary files to
 * delete once the page is no longer shown. Thread-safe for reading; released
 * once.
 */
public final class GeneratedMail {

    private static final Logger LOGGER = LoggerFactory.getLogger(GeneratedMail.class);

    /**
     * A part of the message, by its index in the page.
     *
     * @param name      the name of the attachment (the legacy text of the
     *                  unnamed ones)
     * @param mediaType the media type the message declares for it, or
     *                  {@code null} (MSG)
     * @param charset   the charset of the text written in {@code file} for a text
     *                  part, or {@code null}
     * @param file      the temporary file with its bytes, as the legacy viewer
     *                  wrote them (a text part decoded and written again in
     *                  {@code charset})
     * @param item      the item of the case a partial attachment of a
     *                  {@code .emlx} was found in ({@code LINKED_ITEMS}), whose
     *                  content the page shows instead, or {@code null}
     */
    public record Part(String name, String mediaType, String charset, File file, IItem item) {

        /** What the page shows of the part: the item found in the case, else the temporary file. */
        public IStreamSource content() {
            return item != null ? item : new FileContentSource(file);
        }
    }

    private final File html;
    private final List<Part> parts;
    private final List<File> files;
    private final List<IItem> items;
    private boolean released;

    GeneratedMail(File html, List<Part> parts, List<File> files, List<IItem> items) {
        this.html = html;
        this.parts = List.copyOf(parts);
        this.files = List.copyOf(files);
        this.items = List.copyOf(items);
    }

    /** The page (UTF-8), or {@code null} when the message could not be read (an empty page). */
    public File html() {
        return html;
    }

    /** The parts by index. */
    public List<Part> parts() {
        return parts;
    }

    /**
     * Deletes the temporary files and releases the items found in the case
     * (their own temporary files). Any thread; once.
     */
    public void release() {
        synchronized (this) {
            if (released) {
                return;
            }
            released = true;
        }
        for (File file : files) {
            if (file != null && file.exists() && !file.delete()) {
                LOGGER.debug("Could not delete the temporary file {}", file); //$NON-NLS-1$
            }
        }
        for (IItem item : items) {
            try {
                item.dispose();
            } catch (RuntimeException e) {
                LOGGER.debug("Could not release an item of a partial attachment: {}", e.toString()); //$NON-NLS-1$
            }
        }
    }

    /** Whether {@link #release()} ran. */
    public synchronized boolean isReleased() {
        return released;
    }
}
