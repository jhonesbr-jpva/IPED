package iped.rcp.viewers.reference;

import java.io.File;
import java.io.IOException;
import java.util.function.Predicate;

import org.apache.tika.Tika;
import org.apache.tika.mime.MediaType;

import iped.data.IItem;
import iped.io.IStreamSource;
import iped.properties.ExtraProperties;
import iped.utils.FileContentSource;
import iped.utils.PreviewStreamSource;

/**
 * What the referenced file viewer shows for an item (task T095; inventory
 * VW-08): the port of {@code loadFile}, {@code appendUfedFileId}, {@code load}
 * and the {@code detect*} methods of the legacy {@code ReferencedFileViewer}
 * ({@code ReferencedFileViewer.java:87-162}), without widget nor thread, so
 * the parity harness compares it with the legacy viewer itself.
 *
 * <ol>
 * <li>Only an item is followed (the legacy {@code content instanceof IItem}):
 * other content shows nothing.</li>
 * <li>The query is the {@code LINKED_ITEMS} metadata of the item and, with a
 * {@code UFED_FILE_ID}, the UFED id query (both: {@code (linked) ufed}); no
 * query: nothing is shown and the Metadata part comes to the front.</li>
 * <li>The first item of the query in the case; none: "not found" with the
 * query, and the Metadata part.</li>
 * <li>The content of the referenced item: its view file, typed by what Tika
 * detects in it; else its preview, typed by its extension; else the item
 * itself, with its media type.</li>
 * <li>A type a viewer of the Preview renders is shown by that viewer, in place
 * of the item; another type: "not supported" with the type, and the Metadata
 * part.</li>
 * </ol>
 */
public final class ReferenceResolver {

    /** What the viewer does for an item. */
    public enum Kind {
        /** Not an item: nothing is shown (legacy: no label, no Metadata part). */
        NOT_AN_ITEM,
        /** No query: nothing is shown and the Metadata part comes to the front. */
        NO_QUERY,
        /** The query finds no item: the "not found" label and the Metadata part. */
        NOT_FOUND,
        /** No viewer renders the referenced content: the "not supported" label and the Metadata part. */
        NOT_SUPPORTED,
        /** The referenced content is shown by the viewer of its type. */
        SHOW
    }

    /**
     * The searches of the viewer in the open case: the first item of a query
     * and the escaped name of a field (legacy {@code AttachmentSearcher.getItem}
     * and {@code escapeQuery}, implemented by {@code RcpAttachmentSearcher}).
     */
    public interface Searcher {

        /** The first item {@code luceneQuery} finds, or {@code null}. Reads the index. */
        IItem getItem(String luceneQuery);

        /** {@code text} escaped for a query (a field name). */
        String escapeQuery(String text);
    }

    /** How the types of the referenced content are detected (legacy {@code new Tika()}). */
    public interface Detector {

        /** The type Tika detects in {@code file} (legacy {@code detectType}). */
        String detect(File file) throws IOException;

        /** The type of a file named {@code name} (legacy {@code detectTypeByExtension}). */
        String detectByName(String name);

        /** A detector over {@code tika}. */
        static Detector of(Tika tika) {
            return new Detector() {
                @Override
                public String detect(File file) throws IOException {
                    return tika.detect(file);
                }

                @Override
                public String detectByName(String name) {
                    return tika.detect(name);
                }
            };
        }
    }

    /**
     * What the viewer does for an item.
     *
     * @param kind       what is shown
     * @param query      the query of the reference, or {@code null}
     * @param referenced the item the query found, or {@code null}
     * @param content    the content to show ({@link Kind#SHOW}), or
     *                   {@code null}
     * @param mediaType  the type of the referenced content, or {@code null}
     */
    public record Resolution(Kind kind, String query, IItem referenced, IStreamSource content, String mediaType) {
    }

    private ReferenceResolver() {
    }

    /**
     * What the viewer does for {@code content}. Reads the index and may read
     * the view file of the referenced item: never on the UI thread.
     *
     * @param content   the content of the Preview (the item, when it is one)
     * @param searcher  the searches in the open case, or {@code null} without a
     *                  case (nothing found)
     * @param supported whether a viewer of the Preview renders a type
     * @param detector  the type detection
     * @return the resolution; with {@link Kind#NOT_SUPPORTED} the caller owns
     *         the referenced item, which nothing shows
     * @throws IOException when the view file of the referenced item cannot be
     *                     read (the legacy viewer failed the same way)
     */
    public static Resolution resolve(IStreamSource content, Searcher searcher, Predicate<String> supported,
            Detector detector) throws IOException {
        if (!(content instanceof IItem item)) {
            return new Resolution(Kind.NOT_AN_ITEM, null, null, null, null);
        }
        String query = item.getMetadata().get(ExtraProperties.LINKED_ITEMS);
        query = appendUfedFileId(item, query, searcher);
        if (query == null) {
            return new Resolution(Kind.NO_QUERY, null, null, null, null);
        }
        IItem referenced = searcher == null ? null : searcher.getItem(query);
        if (referenced == null) {
            return new Resolution(Kind.NOT_FOUND, query, null, null, null);
        }
        IStreamSource view;
        String mediaType;
        if (referenced.getViewFile() != null) {
            view = new FileContentSource(referenced.getViewFile());
            mediaType = detector.detect(referenced.getViewFile());
        } else if (referenced.hasPreview()) {
            view = new PreviewStreamSource(referenced);
            mediaType = detector.detectByName("file." + referenced.getPreviewExt()); //$NON-NLS-1$
        } else {
            view = referenced;
            MediaType type = referenced.getMediaType();
            // the legacy viewer failed on an item without a type: unknown content here
            mediaType = type == null ? MediaType.OCTET_STREAM.toString() : type.toString();
        }
        if (supported.test(mediaType)) {
            return new Resolution(Kind.SHOW, query, referenced, view, mediaType);
        }
        return new Resolution(Kind.NOT_SUPPORTED, query, referenced, null, mediaType);
    }

    /**
     * The query with the UFED id query of the item, when it has a
     * {@code UFED_FILE_ID} (legacy {@code appendUfedFileId}).
     */
    public static String appendUfedFileId(IItem item, String query, Searcher searcher) {
        String ufedFileId = item.getMetadata().get(ExtraProperties.UFED_FILE_ID);
        if (ufedFileId == null) {
            return query;
        }
        String field = searcher == null ? ExtraProperties.UFED_ID : searcher.escapeQuery(ExtraProperties.UFED_ID);
        String ufedQuery = field + ":\"" + ufedFileId + "\""; //$NON-NLS-1$ //$NON-NLS-2$
        return query == null ? ufedQuery : "(" + query + ") " + ufedQuery; //$NON-NLS-1$ //$NON-NLS-2$
    }
}
