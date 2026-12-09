package iped.rcp.core.search;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import iped.engine.data.IPEDMultiSource;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.CaseSession;

/**
 * The entries of the query combo of the search bar (task T200, inventory
 * BU-02; legacy {@code BookmarksController.updateUIHistory},
 * {@code BookmarksController.java:127-143}): first the keywords of the case,
 * then, when the history has a query, the legacy separator
 * ({@code BookmarksController.HistoryDelimiter}), then the history, the most
 * recent query first. The separator also comes first when the case has no
 * keyword, as in the legacy combo, whose separator follows only the typed
 * words.
 *
 * <p>
 * The keywords of a case are the keyword list of its processing
 * ({@code -l}), which the processing copies to
 * {@code <case>/iped/palavras-chave.txt} and keeps only the keywords with hits
 * of ({@code Manager.filterKeywords}); the engine reads that file when it opens
 * the case ({@code IPEDSource.loadKeywords}, {@code IPEDSource.java:512-521}:
 * the lines without the blanks at their ends, blank lines left out, each
 * keyword once, in the order of the file), and a multicase lists the keywords
 * of each case once, in the order of the cases ({@code IPEDMultiSource.init}).
 * The legacy combo lists {@code appCase.getKeywords()}, the same list.
 *
 * <p>
 * The history of the RCP is the search history of the preferences, not the
 * typed words of the case (divergence DV-07). A query of the search bar
 * enters it only when it is not blank, not the separator and not a keyword of
 * the case (legacy {@code BookmarksController.addToRecentSearches},
 * {@code BookmarksController.java:60-62}); choosing the separator searches for
 * nothing (the search bar, divergence DV-116).
 *
 * <p>
 * Toolkit free. The keywords are read on any thread: the engine fills them
 * while it opens the case, before the session is published, and never changes
 * them afterwards.
 */
public final class QueryChoices {

    /** Catalog key of the separator between the keywords of the case and the history. */
    public static final String SEPARATOR_KEY = "BookmarksController.HistoryDelimiter"; //$NON-NLS-1$

    private QueryChoices() {
    }

    /** The separator between the keywords of the case and the history, in the language of the UI. */
    public static String separator() {
        return Messages.getString(SEPARATOR_KEY);
    }

    /**
     * The keywords of the case of {@code session}, in the order of the engine
     * ({@code IPEDSource.getKeywords}, the {@code appCase.getKeywords()} of the
     * legacy combo); empty without a session. The source the session reads
     * now: a near-live reload replaces it, and the new source reads the
     * keyword file again. Any thread.
     */
    public static List<String> keywordsOf(CaseSession session) {
        if (session == null) {
            return List.of();
        }
        IPEDMultiSource source = session.getSource();
        Set<String> keywords = source == null ? null : source.getKeywords();
        return keywords == null ? List.of() : List.copyOf(keywords);
    }

    /**
     * The entries of the combo: {@code keywords}, then {@code separator} when
     * {@code history} has a query, then {@code history} (legacy
     * {@code updateUIHistory}).
     *
     * @param keywords  the keywords of the case, in the order of the engine
     * @param history   the history, the most recent query first
     * @param separator the separator ({@link #separator()})
     */
    public static List<String> entries(List<String> keywords, List<String> history, String separator) {
        List<String> entries = new ArrayList<>(keywords.size() + history.size() + 1);
        entries.addAll(keywords);
        if (!history.isEmpty()) {
            entries.add(separator);
            entries.addAll(history);
        }
        return entries;
    }

    /**
     * Whether {@code text} is the separator: no query (legacy
     * {@code AppListener.java:126-128}, which compares the entry as it is).
     */
    public static boolean isSeparator(String text, String separator) {
        return separator.equals(text);
    }

    /**
     * Whether a query searched from the search bar enters the history: not
     * blank, not the separator and not a keyword of the case, the query
     * compared without the blanks at its ends (legacy
     * {@code addToRecentSearches} over the trimmed query of
     * {@code AppListener.java:130-131}).
     *
     * @param query     the query of the search bar
     * @param keywords  the keywords of the case the query was searched in
     * @param separator the separator ({@link #separator()})
     */
    public static boolean entersHistory(String query, Collection<String> keywords, String separator) {
        if (query == null || query.isBlank()) {
            return false;
        }
        String trimmed = query.trim();
        return !trimmed.equals(separator) && !keywords.contains(trimmed);
    }
}
