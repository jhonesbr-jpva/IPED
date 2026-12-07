package iped.rcp.core.search;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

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
 * keywords to the search history, as the legacy {@code done} does. What an
 * import adds is also kept apart ({@link Additions}), so the caller can add it
 * again to the source of the session at the end: in near-live mode a keyword
 * whose hits reach the bookmarks of a source a reload has just replaced, after
 * that source saved them for the new one, would be lost otherwise.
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

    /** The search of a keyword (the default: {@code IPEDSearcher.multiSearch}, as the legacy importer). */
    @FunctionalInterface
    public interface Searcher {
        MultiSearchResult search(IPEDMultiSource source, String keyword) throws Exception;
    }

    /** The search of the legacy importer: the keyword over the whole case, no filter of the UI. */
    public static final Searcher DEFAULT_SEARCHER = (source, keyword) -> new IPEDSearcher(source, keyword)
            .multiSearch();

    /**
     * The bookmarks an import added items to, with those items, and the
     * comments it set (review of the wave 3 integration): what the caller adds
     * again, at the end of the import, to the bookmarks of the source of the
     * session ({@link #applyTo}). Adding an item to a bookmark and setting a
     * comment are idempotent, so adding them again to the source that already
     * has them changes nothing.
     */
    public static final class Additions {

        private final Map<String, ItemIdSet> items = new LinkedHashMap<>();
        private final Map<String, String> comments = new LinkedHashMap<>();

        synchronized void add(String bookmark, ItemIdSet ids) {
            items.computeIfAbsent(bookmark, name -> new ItemIdSet()).addAll(ids);
        }

        synchronized void comment(String bookmark, String comment) {
            comments.put(bookmark, comment);
        }

        /** Whether the import added nothing. */
        public synchronized boolean isEmpty() {
            return items.isEmpty() && comments.isEmpty();
        }

        /** Adds the items to their bookmarks of {@code bookmarks}, in the order of the import, then sets the comments. */
        public synchronized void applyTo(IMultiBookmarks bookmarks) {
            items.forEach((name, ids) -> bookmarks.addBookmark(ids, name));
            comments.forEach(bookmarks::setBookmarkComment);
        }
    }

    private KeywordImport() {
    }

    /**
     * The keywords of a list file: its lines, trimmed, without the blank ones,
     * read as UTF-8 (legacy {@code Util.loadKeywords} with the default charset
     * of the JVM, UTF-8 since Java 18). As in the legacy reader, bytes that are
     * not UTF-8 (a list saved as Windows-1252, say) become the replacement
     * character instead of failing the whole list.
     */
    public static List<String> readKeywords(Path file) throws IOException {
        List<String> keywords = new ArrayList<>();
        // an InputStreamReader replaces malformed input, as the legacy reader
        // does; Files.readAllLines would throw MalformedInputException instead
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(Files.newInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.trim().isEmpty()) {
                    keywords.add(line.trim());
                }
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
        return run(() -> source, keywords, prefix, fileName, listBookmark, keywordBookmarks, progress);
    }

    /**
     * {@link #run(IPEDMultiSource, List, String, String, boolean, boolean, Progress)}
     * over the source of the case as it is at each keyword: in near-live mode
     * a reload replaces the source of the session while the import runs (the
     * replaced one saves its bookmarks before the new one loads them, and is
     * closed one reload later), so each keyword is searched in, and its hits
     * added to the bookmarks of, the source of that moment. Item ids do not
     * change across reloads.
     */
    public static Outcome run(Supplier<IPEDMultiSource> source, List<String> keywords, String prefix,
            String fileName, boolean listBookmark, boolean keywordBookmarks, Progress progress) {
        return run(source, keywords, prefix, fileName, listBookmark, keywordBookmarks, progress, DEFAULT_SEARCHER,
                new Additions());
    }

    /**
     * {@link #run(Supplier, List, String, String, boolean, boolean, Progress)}
     * with the search of each keyword ({@code searcher}), keeping in
     * {@code additions} what it adds to the bookmarks.
     */
    public static Outcome run(Supplier<IPEDMultiSource> source, List<String> keywords, String prefix,
            String fileName, boolean listBookmark, boolean keywordBookmarks, Progress progress, Searcher searcher,
            Additions additions) {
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
                IPEDMultiSource current = source.get();
                MultiSearchResult hits = searcher.search(current, keyword);
                if (hits.getLength() > 0) {
                    withHits.add(keyword);
                    if (listBookmark || keywordBookmarks) {
                        ItemIdSet ids = new ItemIdSet();
                        for (IItemId item : hits.getIterator()) {
                            ids.add(item);
                        }
                        IMultiBookmarks bookmarks = current.getMultiBookmarks();
                        if (listBookmark) {
                            bookmarks.addBookmark(ids, listBookmarkName);
                            additions.add(listBookmarkName, ids);
                        }
                        if (keywordBookmarks) {
                            String name = prefix + " " + keyword; //$NON-NLS-1$
                            bookmarks.addBookmark(ids, name);
                            bookmarks.setBookmarkComment(name, name);
                            additions.add(name, ids);
                            additions.comment(name, name);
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
            String comment = prefix + " " + withHits; //$NON-NLS-1$
            source.get().getMultiBookmarks().setBookmarkComment(listBookmarkName, comment);
            additions.comment(listBookmarkName, comment);
        }
        return new Outcome(keywords, withHits, errors);
    }
}
