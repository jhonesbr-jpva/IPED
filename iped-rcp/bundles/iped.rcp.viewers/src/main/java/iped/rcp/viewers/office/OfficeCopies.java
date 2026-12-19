package iped.rcp.viewers.office;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.tika.mime.MimeTypes;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.OperationCanceledException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemReader;
import iped.io.IStreamSource;
import iped.rcp.viewers.spi.ViewerInput;

/**
 * The copies the Office viewer loads (task T095): the content of an input of
 * the Preview, copied into the session folder (the folder of the temporary
 * files of the RCP, {@code SessionTempFiles}, task T229), with the extension
 * the office recognizes it by. No widget, no UNO: the parity harness runs it.
 *
 * <p>
 * The office never opens the file of the item: the legacy viewer loaded
 * {@code IStreamSource.getTempFile()} — the file of the evidence when the item
 * has one, else a copy in the temporary folder of the JVM — and copied only
 * the slide shows and the spreadsheets ({@code LibreOfficeViewer.java:496-525});
 * here every document is a copy of the viewer, which the viewer deletes once
 * another document replaced it in the frame (the office keeps a loaded
 * document open), so neither the item nor its temporary copy is held by the
 * office when the coordinator releases it, and nothing of the viewer is left
 * outside the session folder (divergence DV-84).
 *
 * <p>
 * Slide shows: a {@code pps} is copied as {@code ppt} and a {@code ppsx} as
 * {@code pptx} with the content type of a presentation, so the office opens
 * them without running the show, as the legacy {@code preventPPSPlay} and
 * {@code convertToPPTX} did ({@code LibreOfficeViewer.java:496-564}).
 *
 * <p>
 * Spreadsheets (step 3/4): the copy of a spreadsheet of less than 20 MB is
 * loaded writable, so Calc takes the highlight of the terms, as the legacy
 * {@code copySpreadsheetToHighlight} copied it and loaded the copy with
 * {@code setReadOnly(false)} ({@code LibreOfficeViewer.java:362-365,506-508};
 * {@link OfficeTypes#loadsWritable}); like every copy, it is deleted once
 * another document replaced it in the frame.
 */
final class OfficeCopies {

    private static final Logger LOGGER = LoggerFactory.getLogger(OfficeCopies.class);

    /** The prefix of the copies in the session folder. */
    static final String PREFIX = "office-"; //$NON-NLS-1$

    /** The extension of a copy whose type has none. */
    static final String DEFAULT_EXTENSION = "tmp"; //$NON-NLS-1$

    /** The part of a PPSX that names the content type of the main part. */
    static final String CONTENT_TYPES = "/[Content_Types].xml"; //$NON-NLS-1$

    /** The content type of the main part of a PPSX, as the legacy viewer replaced it. */
    static final String SLIDESHOW = "presentationml.slideshow"; //$NON-NLS-1$

    /** The content type of the main part of a PPTX. */
    static final String PRESENTATION = "presentationml.presentation"; //$NON-NLS-1$

    private static final int BUFFER_SIZE = 1 << 16;

    /** How much of a CSV is read to tell UTF-8 from the character set of the system. */
    static final int CHARSET_WINDOW = 1 << 20;

    private OfficeCopies() {
    }

    /**
     * Copies the content of {@code input} into {@code folder}. Runs in the load
     * job of the Preview, never on the UI thread.
     *
     * @param input   the input of the Preview (its stream, typed by its view type)
     * @param folder  the session folder
     * @param monitor the monitor of the load: a cancel stops the copy
     * @return the document to load
     * @throws IOException                when the content cannot be read or
     *                                    the copy cannot be written
     * @throws OperationCanceledException when the load was canceled
     */
    static OfficeDocument stage(ViewerInput input, Path folder, IProgressMonitor monitor) throws IOException {
        IStreamSource stream = input.stream();
        String type = input.viewType();
        String extension = extensionOf(stream, type);
        String loadExtension = OfficeTypes.loadExtension(extension, type);
        Path copy = Files.createTempFile(Files.createDirectories(folder), PREFIX, "." + loadExtension); //$NON-NLS-1$
        boolean done = false;
        try {
            try (InputStream in = stream.getSeekableInputStream(); OutputStream out = Files.newOutputStream(copy)) {
                byte[] buffer = new byte[BUFFER_SIZE];
                for (int read; (read = in.read(buffer)) >= 0;) {
                    if (monitor.isCanceled()) {
                        throw new OperationCanceledException();
                    }
                    out.write(buffer, 0, read);
                }
            }
            if (OfficeTypes.needsPresentationContentType(extension, type)) {
                try {
                    rewritePresentationContentType(copy);
                } catch (IOException | RuntimeException e) {
                    // as the legacy convertToPPTX: the copy is loaded as it is
                    LOGGER.debug("The content type of the slide show {} could not be changed: {}", input.name(), //$NON-NLS-1$
                            e.toString());
                }
            }
            String[] options = OfficeTypes.importOptions(type,
                    OfficeTypes.needsCharsetCheck(type) && startsAsUtf8(copy));
            boolean writable = OfficeTypes.loadsWritable(type, Files.size(copy));
            done = true;
            return new OfficeDocument(input.stamp(), copy, input.name(), type, input.highlightTerms(),
                    !loadExtension.equals(extension), options == null ? null : options[0],
                    options == null ? null : options[1], writable);
        } finally {
            if (!done) {
                delete(copy);
            }
        }
    }

    /**
     * The extension of the content: the type of the item (the extension the
     * processing gave it, as {@code Item.getTempFile} names its copy), else its
     * own extension, else the first extension of {@code contentType} in the
     * type registry, else {@value #DEFAULT_EXTENSION}.
     */
    static String extensionOf(IStreamSource stream, String contentType) {
        if (stream instanceof IItemReader item) {
            if (OfficeTypes.isSafeExtension(item.getType())) {
                return item.getType();
            }
            if (OfficeTypes.isSafeExtension(item.getExt())) {
                return item.getExt();
            }
        }
        if (contentType != null) {
            try {
                String extension = MimeTypes.getDefaultMimeTypes().forName(contentType).getExtension();
                if (extension.startsWith(".")) { //$NON-NLS-1$
                    extension = extension.substring(1);
                }
                if (OfficeTypes.isSafeExtension(extension)) {
                    return extension;
                }
            } catch (Exception e) {
                LOGGER.debug("No extension for the type {}: {}", contentType, e.toString()); //$NON-NLS-1$
            }
        }
        return DEFAULT_EXTENSION;
    }

    /**
     * Gives a PPSX copy the content type of a presentation, in place: the
     * first {@value #SLIDESHOW} of each line of {@value #CONTENT_TYPES}
     * becomes {@value #PRESENTATION}, as the legacy {@code convertToPPTX}
     * ({@code LibreOfficeViewer.java:527-564}), which read the part with the
     * default charset and wrote it back with the line separator of the system;
     * here the part is UTF-8, as Open XML defines it, and its line ends stay.
     *
     * @return whether the part changed
     */
    static boolean rewritePresentationContentType(Path pptx) throws IOException {
        try (FileSystem zip = FileSystems.newFileSystem(pptx, (ClassLoader) null)) {
            Path types = zip.getPath(CONTENT_TYPES);
            if (!Files.isRegularFile(types)) {
                return false;
            }
            String text = new String(Files.readAllBytes(types), StandardCharsets.UTF_8);
            String changed = replaceFirstPerLine(text, SLIDESHOW, PRESENTATION);
            if (changed.equals(text)) {
                return false;
            }
            Files.write(types, changed.getBytes(StandardCharsets.UTF_8));
            return true;
        }
    }

    /** {@code text} with the first {@code from} of each line replaced by {@code to}, the line ends kept. */
    static String replaceFirstPerLine(String text, String from, String to) {
        StringBuilder out = new StringBuilder(text.length() + 16);
        int start = 0;
        while (start < text.length()) {
            int end = text.indexOf('\n', start);
            int next = end < 0 ? text.length() : end + 1;
            String line = text.substring(start, next);
            int at = line.indexOf(from);
            if (at >= 0) {
                line = line.substring(0, at) + to + line.substring(at + from.length());
            }
            out.append(line);
            start = next;
        }
        return out.toString();
    }

    /**
     * Whether the first {@value #CHARSET_WINDOW} bytes of {@code file} are
     * valid UTF-8 (a sequence cut by the end of the window is not an error).
     */
    static boolean startsAsUtf8(Path file) throws IOException {
        byte[] head;
        boolean whole;
        try (InputStream in = Files.newInputStream(file)) {
            head = in.readNBytes(CHARSET_WINDOW);
            whole = in.read() < 0;
        }
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        return !decoder.decode(ByteBuffer.wrap(head), CharBuffer.allocate(head.length + 1), whole).isError();
    }

    /**
     * Deletes a copy; a failure (the office still holding it) is only logged.
     *
     * @return whether the file is gone
     */
    static boolean delete(Path file) {
        if (file == null) {
            return true;
        }
        try {
            Files.deleteIfExists(file);
            return true;
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("The copy {} of the Office viewer is not deleted yet: {}", file, e.toString()); //$NON-NLS-1$
            return false;
        }
    }
}
