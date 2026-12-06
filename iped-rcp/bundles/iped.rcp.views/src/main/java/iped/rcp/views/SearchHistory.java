package iped.rcp.views;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.core.runtime.preferences.InstanceScope;
import org.osgi.service.prefs.BackingStoreException;
import org.osgi.service.prefs.Preferences;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The search history of the search bar (inventory BU-02, parity
 * {@code QueryComboBox}): the queries run, most recent first, without
 * duplicates and capped, persisted in the preferences of the workspace area
 * (divergence DV-07) instead of the typed words of the bookmarks state.
 *
 * <p>
 * Task T153 (inventory BU-06 and BU-07): besides the search bar, the context
 * menu of the results views writes it, as the legacy menu writes the typed
 * words: "Import keywords" adds the keywords with hits
 * ({@code KeywordListImporter.done}) and "Clear search history" empties it
 * ({@code MenuListener.java:349-352}). The search bar listens to it and shows
 * it anew. UI thread only.
 */
public final class SearchHistory {

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchHistory.class);

    private static final String PREFS_NODE = "iped.rcp.views";
    private static final String PREF_HISTORY = "search.history";
    private static final String SEPARATOR = "\n";

    /** How many queries the history keeps (the most recent ones). */
    static final int LIMIT = 50;

    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    private SearchHistory() {
    }

    /** The queries of the history, most recent first. */
    public static List<String> load() {
        String stored = prefs().get(PREF_HISTORY, "");
        List<String> history = new ArrayList<>();
        for (String entry : stored.split(SEPARATOR)) {
            if (!entry.isBlank()) {
                history.add(entry);
            }
        }
        return history;
    }

    /** Puts {@code query} first, dropping its older entry; a blank query is ignored. */
    public static void add(String query) {
        addAll(List.of(query));
    }

    /**
     * Puts each query first in turn, so the last one ends first, as the legacy
     * {@code addToTypedWords} calls of the keyword import do; blank queries
     * are ignored. Saves and notifies once.
     */
    public static void addAll(List<String> queries) {
        List<String> history = load();
        boolean changed = false;
        for (String query : queries) {
            if (query == null || query.isBlank()) {
                continue;
            }
            history.remove(query);
            history.add(0, query);
            changed = true;
        }
        if (!changed) {
            return;
        }
        while (history.size() > LIMIT) {
            history.remove(history.size() - 1);
        }
        save(history);
    }

    /** Empties the history (legacy {@code clearTypedWords}). */
    public static void clear() {
        save(List.of());
    }

    /**
     * Calls {@code listener} after every change of the history (UI thread).
     *
     * @return the action that removes the listener
     */
    public static Runnable addListener(Runnable listener) {
        LISTENERS.add(listener);
        return () -> LISTENERS.remove(listener);
    }

    private static void save(List<String> history) {
        Preferences prefs = prefs();
        prefs.put(PREF_HISTORY, String.join(SEPARATOR, history));
        try {
            prefs.flush();
        } catch (BackingStoreException e) {
            LOGGER.warn("Could not persist the search history", e);
        }
        for (Runnable listener : LISTENERS) {
            listener.run();
        }
    }

    private static Preferences prefs() {
        return InstanceScope.INSTANCE.getNode(PREFS_NODE);
    }
}
