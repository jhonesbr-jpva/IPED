package iped.rcp.core.search;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.data.IMultiBookmarks;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.ItemIdSet;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;

/**
 * "Import keywords" of the results context menu (task T153, inventory BU-06):
 * the loop of the legacy {@code KeywordListImporter} over a keyword list.
 * Each keyword is a search over the whole case ({@code IPEDSearcher.multiSearch},
 * no filter of the UI); a keyword with hits counts as imported and, when
 * asked, its hits go to a bookmark for the whole list
 * ("{@code <prefix> <file name>}", commented with the imported keywords) and
 * to one bookmark per keyword ("{@code <prefix> <keyword>}", commented with its
 * name). A keyword the query parser refuses is an error; a cancel stops before
 * the next keyword. The caller saves the bookmarks and adds the imported
 * keywords to the search history, as the legacy {@code done} does.
 */
public final class KeywordImport {

    private static final Logger LOGGER = LoggerFactory.getLogger(KeywordImport.class);

    /** The progress of an import: one step per keyword. */
    public interface Progress {

        /** Whether the import was canceled: it stops before the next keyword. */
        boolean isCanceled();

        /** The import has {@code max} steps. */
        void setMaximum(long max);

        /** {@code done} steps are done. */
        void setProgress(long done);
    }

    /**
     * What an import did.
     *
     * @param keywords
     *            the keywords of the list, in order
     * @param withHits
     *            the keywords with hits, in order (the imported ones)
     * @param errors
     *            the keywords the search refused, in order
     */
    public record Outcome(List<String> keywords, List<String> withHits, List<String> errors) {

        public Outcome {
            keywords = List.copyOf(keywords);
            withHits = List.copyOf(withHits);
            errors = List.copyOf(errors);
        }
    }

    private KeywordImport() {
    }

    /**
     * The keywords of a list file: its lines, trimmed, without the blank ones,
     * read as UTF-8 (legacy {@code Util.loadKeywords} with the default charset
     * of the JVM, UTF-8 since Java 18).
     */
    public static List<String> readKeywords(Path file) throws IOException {
        List<String> keywords = new ArrayList<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (!line.trim().isEmpty()) {
                keywords.add(line.trim());
            }
        }
        return keywords;
    }

    /**
     * Searches each keyword in {@code source} and bookmarks the hits as asked.
     * Changes the bookmarks in memory only.
     *
     * @param prefix
     *            the start of the bookmark names (legacy
     *            {@code KeywordListImporter.BookmarkPrefix})
     * @param fileName
     *            the name of the list file, trimmed
     * @param listBookmark
     *            whether the hits of every keyword go to one bookmark for the
     *            list
     * @param keywordBookmarks
     *            whether the hits of each keyword go to a bookmark of its own
     */
    public static Outcome run(IPEDMultiSource source, List<String> keywords, String prefix, String fileName,
            boolean listBookmark, boolean keywordBookmarks, Progress progress) {
        IMultiBookmarks bookmarks = source.getMultiBookmarks();
        String listBookmarkName = prefix + " " + fileName; //$NON-NLS-1$
        List<String> withHits = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        progress.setMaximum(keywords.size());
        int done = 0;
        for (String keyword : keywords) {
            if (progress.isCanceled()) {
                break;
            }
            try {
                MultiSearchResult hits = new IPEDSearcher(source, keyword).multiSearch();
                if (hits.getLength() > 0) {
                    withHits.add(keyword);
                    if (listBookmark || keywordBookmarks) {
                        ItemIdSet ids = new ItemIdSet();
                        for (IItemId item : hits.getIterator()) {
                            ids.add(item);
                        }
                        if (listBookmark) {
                            bookmarks.addBookmark(ids, listBookmarkName);
                        }
                        if (keywordBookmarks) {
                            String name = prefix + " " + keyword; //$NON-NLS-1$
                            bookmarks.addBookmark(ids, name);
                            bookmarks.setBookmarkComment(name, name);
                        }
                    }
                }
                progress.setProgress(++done);
            } catch (Exception e) {
                // the legacy counts any failure of a keyword as a syntax error
                LOGGER.debug("Keyword '{}' not imported", keyword, e);
                errors.add(keyword);
            }
        }
        if (listBookmark && !withHits.isEmpty()) {
            bookmarks.setBookmarkComment(listBookmarkName, prefix + " " + withHits); //$NON-NLS-1$
        }
        return new Outcome(keywords, withHits, errors);
    }
}
