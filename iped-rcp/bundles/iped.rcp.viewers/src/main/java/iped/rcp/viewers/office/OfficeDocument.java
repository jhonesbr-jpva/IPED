package iped.rcp.viewers.office;

import java.nio.file.Path;
import java.util.Set;

/**
 * A document the Office viewer loads (task T095): the copy of the content of
 * one input of the Preview, written by {@link OfficeCopies} into the session
 * folder, which the viewer deletes once another document (or the blank one)
 * replaced it in the frame, and at the end.
 *
 * @param stamp       the stamp of the input of the Preview
 * @param file        the copy, with the extension the office loads it by
 * @param name        the name of the content, for the logs
 * @param contentType the media type of the content
 * @param terms       the highlight terms of the input (step 3/4: highlighted
 *                    in the document, in the legacy order of the terms)
 * @param slideShow   whether the content was a slide show ({@code pps},
 *                    {@code ppsx}), copied as a presentation so the office does
 *                    not run it
 * @param filterName    the import filter the office must use, or {@code null}
 *                      for the one it detects ({@link OfficeTypes#importOptions})
 * @param filterOptions the options of that filter, or {@code null}
 * @param writable      whether the copy is loaded writable: a spreadsheet of
 *                      less than 20 MB, which Calc highlights only then
 *                      ({@link OfficeTypes#loadsWritable}, step 3/4)
 */
public record OfficeDocument(long stamp, Path file, String name, String contentType, Set<String> terms,
        boolean slideShow, String filterName, String filterOptions, boolean writable) {

    public OfficeDocument {
        terms = terms == null ? Set.of() : Set.copyOf(terms);
    }
}
