package iped.rcp.specialized.map;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.browser.BrowserFunction;
import org.eclipse.swt.browser.ProgressAdapter;
import org.eclipse.swt.browser.ProgressEvent;
import org.eclipse.swt.widgets.Display;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The bridge between the map page and Java (task T137; research R15.5 and
 * R15.7): the {@code BrowserFunction}s behind the {@code window.app} of the
 * page ({@code ipedmap.js}) and the queue of the commands Java sends to the
 * page.
 *
 * <p>
 * Page to Java: each callback of the page carries the generation of the page
 * ({@link #newPage()}); a callback of a page the bridge replaced is ignored.
 * The Java side of a {@code BrowserFunction} runs on the UI thread inside the
 * call of the page: it only records and posts the rest to the listener with
 * {@code Display.asyncExec}, never calls {@code evaluate} (a deadlock on Edge).
 * The selection by area or radius comes in blocks of 2000 marker ids, joined
 * here before the listener gets them.
 *
 * <p>
 * Java to page: the commands are scripts, run one by one with
 * {@code execute} only, in the order they are sent, and queued until the page
 * says it loaded ({@code __ipedMapReady}, after the {@code initialize()} of its
 * body; asked again when the engine reports the end of the navigation, in case
 * the page called before the function existed). A new page drops the queue of
 * the previous one.
 *
 * <p>
 * UI thread only.
 */
public final class MapBridge {

    private static final Logger LOGGER = LoggerFactory.getLogger(MapBridge.class);

    /** {@code BrowserFunction}s of the page ({@code ipedmap.js}). */
    public static final String READY_FUNCTION = "__ipedMapReady"; //$NON-NLS-1$
    public static final String CLICK_FUNCTION = "__ipedMapClick"; //$NON-NLS-1$
    public static final String CHECK_FUNCTION = "__ipedMapCheck"; //$NON-NLS-1$
    public static final String SELECT_FUNCTION = "__ipedMapSelect"; //$NON-NLS-1$
    public static final String KML_FUNCTION = "__ipedMapKml"; //$NON-NLS-1$
    public static final String TILES_FUNCTION = "__ipedMapTiles"; //$NON-NLS-1$
    public static final String NOTE_FUNCTION = "__ipedMapNote"; //$NON-NLS-1$
    public static final String API_FUNCTION = "__ipedMapApi"; //$NON-NLS-1$

    /** The marker ids of one block of a selection by area or radius ({@code ipedmap.js}). */
    public static final int SELECTION_BLOCK = 2000;

    /**
     * The first delay, in milliseconds, of the asks for the ready signal of a
     * new page, which double up to {@value #MAX_ASK_DELAY_MS}; the bridge stops
     * asking after {@value #ASK_FOR_MS} ms and logs a WARN.
     */
    static final int FIRST_ASK_DELAY_MS = 250;
    static final int MAX_ASK_DELAY_MS = 2000;
    static final int ASK_FOR_MS = 60_000;

    /** What the page asks of the application. Called on the UI thread, outside the call of the page. */
    public interface Listener {

        /** The page loaded: the queued commands were run. */
        void ready();

        /**
         * A marker was clicked ({@code markerMouseClickedBF}): its id as the
         * page names it, the mouse button and whether Shift and Ctrl were down.
         */
        void markerClicked(String markerId, int button, boolean shift, boolean ctrl);

        /** The marking of a marker changed in the page (its popup or Ctrl+click). */
        void markerChecked(String markerId, boolean checked);

        /** A selection by area or radius picked these markers ({@code selectMarkerBF}). */
        void markersPicked(List<String> markerIds);

        /** "Export KML" of the toolbar. */
        void exportKml();

        /** "Change tile server" of the toolbar ({@code getMap().fireChangeTileServer()}). */
        void changeTileServer();

        /**
         * The script of the Maps JavaScript API of the Google mode
         * ({@code script#mapsapi} of the page, {@link MapPage}) did not load in
         * the page of generation {@code page}, still the page the bridge serves
         * (task T137 (b)): the map shows no tiles of Google. The report of a
         * page replaced in the meantime is dropped.
         */
        void mapsApiFailed(long page);
    }

    private final Browser browser;
    private final Listener listener;
    private final List<String> queue = new ArrayList<>();
    private final Map<Integer, List<String>> pickedBlocks = new HashMap<>();
    private long generation;
    private boolean ready;
    private long executed;
    private int alerts;
    private Consumer<String> noteProbe;

    /** Installs the bridge on {@code browser}: its functions and the fallback of the ready signal. */
    public MapBridge(Browser browser, Listener listener) {
        this.browser = browser;
        this.listener = listener;
        function(READY_FUNCTION, this::onReady);
        function(CLICK_FUNCTION, this::onClick);
        function(CHECK_FUNCTION, this::onCheck);
        function(SELECT_FUNCTION, this::onSelect);
        function(KML_FUNCTION, arguments -> {
            if (current(arguments)) {
                post(listener::exportKml);
            }
            return null;
        });
        function(TILES_FUNCTION, arguments -> {
            if (current(arguments)) {
                post(listener::changeTileServer);
            }
            return null;
        });
        function(NOTE_FUNCTION, this::onNote);
        function(API_FUNCTION, arguments -> {
            if (current(arguments)) {
                long page = generation;
                post(() -> {
                    // the page may have been replaced before this runs: its report is then stale
                    if (page == generation) {
                        listener.mapsApiFailed(page);
                    }
                });
            }
            return null;
        });
        browser.addProgressListener(new ProgressAdapter() {
            @Override
            public void completed(ProgressEvent event) {
                if (!browser.isDisposed() && !ready) {
                    browser.execute("if(window.__ipedMapAnnounce){window.__ipedMapAnnounce();}"); //$NON-NLS-1$
                }
            }
        });
    }

    /**
     * A new map page is about to be shown: the commands of the previous one
     * are dropped, and the bridge waits for the new one to load. Besides the
     * signal of the page and the end of the navigation, the bridge asks the
     * page again for its signal from time to time, in case both came before the
     * functions of the bridge existed in it.
     *
     * @return the generation of the new page, for its options
     */
    public long newPage() {
        long page = dropPage();
        askForReady(page, FIRST_ASK_DELAY_MS, 0);
        return page;
    }

    /**
     * The page is replaced by one that is no map page (the empty page of a
     * closed case): its commands are dropped, and nothing is waited for.
     *
     * @return the generation of the replacement
     */
    public long dropPage() {
        generation++;
        ready = false;
        queue.clear();
        pickedBlocks.clear();
        return generation;
    }

    private void askForReady(long page, int delay, int waited) {
        if (browser.isDisposed()) {
            return;
        }
        browser.getDisplay().timerExec(delay, () -> {
            if (browser.isDisposed() || page != generation || ready) {
                return;
            }
            if (waited + delay >= ASK_FOR_MS) {
                LOGGER.warn("The map page {} did not signal that it loaded in {} s", page, ASK_FOR_MS / 1000); //$NON-NLS-1$
                return;
            }
            browser.execute("if(window.__ipedMapAnnounce){window.__ipedMapAnnounce();}"); //$NON-NLS-1$
            askForReady(page, Math.min(delay * 2, MAX_ASK_DELAY_MS), waited + delay);
        });
    }

    /** The generation of the page the bridge serves. */
    public long generation() {
        return generation;
    }

    /** Whether the page loaded and takes commands at once. */
    public boolean isReady() {
        return ready;
    }

    /**
     * Runs {@code command} in the page, after the ones sent before: at once
     * when the page loaded, else when it does. {@code null} is ignored.
     */
    public void send(String command) {
        if (command == null || command.isEmpty()) {
            return;
        }
        if (ready) {
            execute(command);
        } else {
            queue.add(command);
        }
    }

    /** Runs every command of {@code commands}, in order ({@link #send}). */
    public void sendAll(List<String> commands) {
        for (String command : commands) {
            send(command);
        }
    }

    /** Commands run in the pages so far (probe of the SWTBot harness). */
    public long executed() {
        return executed;
    }

    /** Commands waiting for the page to load (probe). */
    public int queued() {
        return queue.size();
    }

    /** Alerts the pages raised so far (probe of the SWTBot harness: the malicious fixture). */
    public int alerts() {
        return alerts;
    }

    /** Hands each note of the page (alerts, errors) to {@code probe} too (SWTBot harness); {@code null} stops. */
    public void setNoteProbe(Consumer<String> probe) {
        noteProbe = probe;
    }

    private void execute(String command) {
        if (browser.isDisposed()) {
            return;
        }
        if (!browser.execute(command)) {
            LOGGER.debug("The map page did not take a command of {} characters", command.length()); //$NON-NLS-1$
        }
        executed++;
    }

    // ------------------------------------------------------------------
    // page to Java

    private Object onReady(Object[] arguments) {
        if (!current(arguments)) {
            return null;
        }
        long page = generation;
        post(() -> {
            if (page != generation || ready) {
                return;
            }
            ready = true;
            List<String> pending = new ArrayList<>(queue);
            queue.clear();
            LOGGER.debug("Map page {} loaded: {} queued commands run", page, pending.size()); //$NON-NLS-1$
            for (String command : pending) {
                execute(command);
            }
            listener.ready();
        });
        return null;
    }

    private Object onClick(Object[] arguments) {
        if (!current(arguments) || arguments.length < 4) {
            return null;
        }
        String markerId = String.valueOf(arguments[1]);
        int button = arguments[2] instanceof Number number ? number.intValue() : 0;
        String modifiers = String.valueOf(arguments[3]);
        // the legacy JSInterfaceFunctionsOpenStreet.markerMouseClickedBF: "shift" and "ctrl" in the text
        boolean shift = modifiers.contains("shift"); //$NON-NLS-1$
        boolean ctrl = modifiers.contains("ctrl"); //$NON-NLS-1$
        post(() -> listener.markerClicked(markerId, button, shift, ctrl));
        return null;
    }

    private Object onCheck(Object[] arguments) {
        if (!current(arguments) || arguments.length < 3) {
            return null;
        }
        String markerId = String.valueOf(arguments[1]);
        boolean checked = Boolean.TRUE.equals(arguments[2]);
        post(() -> listener.markerChecked(markerId, checked));
        return null;
    }

    private Object onSelect(Object[] arguments) {
        if (!current(arguments) || arguments.length < 4 || !(arguments[1] instanceof Number index)
                || !(arguments[2] instanceof Number total)) {
            return null;
        }
        int block = index.intValue();
        int blocks = total.intValue();
        if (blocks <= 0 || blocks > 100_000 || block < 0 || block >= blocks) {
            return null;
        }
        List<String> ids = new ArrayList<>();
        if (arguments[3] instanceof Object[] array) {
            for (Object id : array) {
                ids.add(String.valueOf(id));
            }
        }
        if (block == 0) {
            pickedBlocks.clear();
        }
        pickedBlocks.put(block, ids);
        if (block == blocks - 1) {
            List<String> picked = new ArrayList<>();
            for (int i = 0; i < blocks; i++) {
                List<String> part = pickedBlocks.get(i);
                if (part == null) {
                    LOGGER.debug("Selection of the map page without its block {} of {}: ignored", i, blocks); //$NON-NLS-1$
                    pickedBlocks.clear();
                    return null;
                }
                picked.addAll(part);
            }
            pickedBlocks.clear();
            post(() -> listener.markersPicked(picked));
        }
        return null;
    }

    private Object onNote(Object[] arguments) {
        if (!current(arguments) || arguments.length < 2) {
            return null;
        }
        String note = String.valueOf(arguments[1]);
        if (note.startsWith("alert: ") || note.startsWith("app.alert: ")) { //$NON-NLS-1$ //$NON-NLS-2$
            alerts++;
        }
        // the errors the page reports (the legacy WebView printed them on the console), D-6 among them
        LOGGER.debug("Map page: {}", note); //$NON-NLS-1$
        Consumer<String> probe = noteProbe;
        if (probe != null) {
            probe.accept(note);
        }
        return null;
    }

    /** Whether the first argument of a callback is the generation of the page the bridge serves. */
    private boolean current(Object[] arguments) {
        return arguments != null && arguments.length > 0 && arguments[0] instanceof Number number
                && number.longValue() == generation;
    }

    private void post(Runnable action) {
        Display display = browser.getDisplay();
        display.asyncExec(() -> {
            if (!browser.isDisposed()) {
                try {
                    action.run();
                } catch (RuntimeException e) {
                    LOGGER.warn("A request of the map page failed", e); //$NON-NLS-1$
                }
            }
        });
    }

    private void function(String name, Function<Object[], Object> handler) {
        new BrowserFunction(browser, name) {
            @Override
            public Object function(Object[] arguments) {
                try {
                    return handler.apply(arguments == null ? new Object[0] : arguments);
                } catch (RuntimeException e) {
                    LOGGER.warn("Bridge function {} of the map page failed", name, e); //$NON-NLS-1$
                    return null;
                }
            }
        };
    }
}
