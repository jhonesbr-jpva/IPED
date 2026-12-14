package iped.rcp.viewers.web;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.eclipse.core.commands.ParameterizedCommand;
import org.eclipse.e4.core.commands.ECommandService;
import org.eclipse.e4.core.commands.EHandlerService;
import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.commands.MBindingTable;
import org.eclipse.e4.ui.model.application.commands.MCommand;
import org.eclipse.e4.ui.model.application.commands.MKeyBinding;
import org.eclipse.jface.bindings.keys.KeySequence;
import org.eclipse.jface.bindings.keys.KeyStroke;
import org.eclipse.jface.bindings.keys.ParseException;
import org.eclipse.swt.SWT;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.browser.BrowserFunction;
import org.eclipse.swt.browser.ProgressAdapter;
import org.eclipse.swt.browser.ProgressEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The window shortcuts of the workbench while the focus is inside a web
 * viewer (task T128; research R15.5; inventory KB-07): the Edge WebView2 of
 * SWT 3.126 delivers no key event to SWT, so the key bindings of the window do
 * not fire while a page has the focus, where the legacy UI had them global
 * ({@code KeyEventDispatcher}, {@code App.java:899-929}).
 *
 * <p>
 * The keyboard shim of the page ({@code ipedkeys.js}) catches, in the capture
 * phase of its window, the keys of the bindings of the window binding table of
 * the application model ({@value #WINDOW_BINDING_TABLE},
 * {@code Application.e4xmi:104-107}: today {@code M1+B}, the bookmark manager,
 * and {@code M1+Q}, Exit; the bindings that task T105 adds there come along),
 * keeps them from the page and hands them to the {@code BrowserFunction}
 * {@value #KEY_FUNCTION}; the forwarder runs the command of the binding through
 * the handler service of the e4 context of the viewer, on the UI thread, by
 * {@code Display.asyncExec} (never inside the call of the page). Every other
 * key goes on to the page and to the engine, which keeps its own shortcuts in
 * the viewers of evidence (F12, Ctrl+Shift+I, F5, Ctrl+R, Ctrl+P, Ctrl+S: user
 * decision DS-05 (b)); Alt+Left/Right reach the navigation veto of
 * {@link WebSurface}.
 *
 * <p>
 * The shim goes into a page with the head injection ({@link #keyConfig()},
 * {@link BrowserShims.Page#withKeys}) and, for every page, again after it loads
 * ({@code ProgressListener.completed}, by {@code execute}; once per document).
 *
 * <p>
 * Engines: on Edge the page forwards the keys. On WebKitGTK the shim stays out:
 * SWT 3.126 hands every key event of the web view to the {@code Browser}
 * control ({@code WebKit.java:360-420}), where the binding dispatcher of the
 * workbench, a display filter, already runs the binding, and forwarding them
 * from the page too would run the command twice (to be confirmed by the
 * WebKitGTK half of spike S1, task T154). The system property
 * {@value #MODE_PROP} ({@code auto}, {@code page} or {@code native}) overrides
 * the choice for that leg.
 *
 * <p>
 * UI thread.
 */
public final class BrowserKeyForwarder {

    private static final Logger LOGGER = LoggerFactory.getLogger(BrowserKeyForwarder.class);

    /** Element id of the binding table of the workbench window in the application model. */
    public static final String WINDOW_BINDING_TABLE = "iped.rcp.app.bindingtable.window"; //$NON-NLS-1$

    /** {@code BrowserFunction} the keyboard shim hands the keys to. */
    public static final String KEY_FUNCTION = "__ipedKey"; //$NON-NLS-1$

    /** System property that overrides where the keys are caught: {@code auto}, {@code page} or {@code native}. */
    public static final String MODE_PROP = "iped.rcp.browser.keyForwarding"; //$NON-NLS-1$

    private static final String DATA_KEY = "iped.rcp.viewers.web.keyForwarder"; //$NON-NLS-1$

    /** Where the window shortcuts of a browser are caught. */
    enum Mode {
        /** By the keyboard shim of the page (Edge). */
        PAGE,
        /** By SWT and the binding dispatcher of the workbench (WebKitGTK). */
        NATIVE
    }

    /** A window shortcut: the key the page matches and the command it runs. */
    record KeySpec(String id, boolean ctrl, boolean alt, boolean shift, boolean meta, String key, String commandId) {
    }

    private final Browser browser;
    private final IEclipseContext context;
    private final Map<String, KeySpec> keys;
    private final Mode mode;

    private BrowserKeyForwarder(Browser browser, IEclipseContext context, List<KeySpec> keys, Mode mode) {
        this.browser = browser;
        this.context = context;
        this.mode = mode;
        Map<String, KeySpec> byId = new LinkedHashMap<>();
        for (KeySpec key : keys) {
            byId.putIfAbsent(key.id(), key);
        }
        this.keys = byId;
    }

    /**
     * Forwards the window shortcuts of the pages of {@code browser} to the
     * commands of the bindings, run in {@code context} (the context of the
     * viewer part, or of its window). Once per browser: a second call gives
     * the first forwarder. UI thread.
     */
    public static BrowserKeyForwarder install(Browser browser, IEclipseContext context) {
        Object existing = browser.getData(DATA_KEY);
        if (existing instanceof BrowserKeyForwarder forwarder) {
            return forwarder;
        }
        List<KeySpec> keys = windowKeys(context.get(MApplication.class));
        Mode mode = mode(System.getProperty(MODE_PROP), browser.getBrowserType());
        BrowserKeyForwarder forwarder = new BrowserKeyForwarder(browser, context, keys, mode);
        browser.setData(DATA_KEY, forwarder);
        if (mode == Mode.PAGE && !keys.isEmpty()) {
            new BrowserFunction(browser, KEY_FUNCTION) {
                @Override
                public Object function(Object[] arguments) {
                    forwarder.forwarded(arguments);
                    return null;
                }
            };
            browser.addProgressListener(new ProgressAdapter() {
                @Override
                public void completed(ProgressEvent event) {
                    forwarder.installInPage();
                }
            });
            forwarder.installInPage();
        }
        LOGGER.debug("Window shortcuts of a web viewer: {} caught by the {}", forwarder.keys.keySet(), //$NON-NLS-1$
                mode == Mode.PAGE ? "page" : "engine and SWT"); //$NON-NLS-1$ //$NON-NLS-2$
        return forwarder;
    }

    /** The forwarder installed on {@code browser}, or {@code null}. */
    public static BrowserKeyForwarder of(Browser browser) {
        return browser.getData(DATA_KEY) instanceof BrowserKeyForwarder forwarder ? forwarder : null;
    }

    /**
     * The key configuration of the keyboard shim, as the JSON of
     * {@code window.__ipedKeyConfig}, for the head injection of a page
     * ({@link BrowserShims.Page#withKeys}); {@code null} when the page does not
     * catch the keys (WebKitGTK, or no window shortcut). Any thread.
     */
    public String keyConfig() {
        if (mode != Mode.PAGE || keys.isEmpty()) {
            return null;
        }
        return keyConfig(new ArrayList<>(keys.values()));
    }

    /** The ids (key sequences) of the window shortcuts the pages forward, in model order. */
    public List<String> forwardedKeys() {
        return mode == Mode.PAGE ? List.copyOf(keys.keySet()) : List.of();
    }

    /** Installs the keyboard shim in the document shown, once per document. */
    private void installInPage() {
        if (browser.isDisposed()) {
            return;
        }
        String config = keyConfig();
        if (config != null) {
            browser.execute("window.__ipedKeyConfig=" + config + ";\n" + BrowserShims.resource(BrowserShims.KEYS)); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    /** {@code __ipedKey(id)}: posts the command of the shortcut, never runs it inside the call of the page. */
    private void forwarded(Object[] arguments) {
        if (arguments == null || arguments.length == 0) {
            return;
        }
        KeySpec key = keys.get(String.valueOf(arguments[0]));
        if (key == null) {
            LOGGER.debug("Unknown window shortcut from a web page: {}", arguments[0]); //$NON-NLS-1$
            return;
        }
        browser.getDisplay().asyncExec(() -> run(key));
    }

    private void run(KeySpec key) {
        if (browser.isDisposed()) {
            return;
        }
        try {
            ECommandService commands = context.get(ECommandService.class);
            EHandlerService handlers = context.get(EHandlerService.class);
            if (commands == null || handlers == null) {
                LOGGER.debug("No command service for the window shortcut {}", key.id()); //$NON-NLS-1$
                return;
            }
            ParameterizedCommand command = commands.createCommand(key.commandId(), null);
            if (command == null) {
                LOGGER.debug("Command {} of the window shortcut {} is unknown", key.commandId(), key.id()); //$NON-NLS-1$
                return;
            }
            if (handlers.canExecute(command)) {
                LOGGER.debug("Window shortcut {} from a web page runs {}", key.id(), key.commandId()); //$NON-NLS-1$
                handlers.executeHandler(command);
            } else {
                LOGGER.debug("Window shortcut {}: {} is not enabled", key.id(), key.commandId()); //$NON-NLS-1$
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Window shortcut {} from a web page failed", key.id(), e); //$NON-NLS-1$
        }
    }

    // ------------------------------------------------------------------
    // rules (no display)

    /**
     * Where the keys of a browser of engine {@code browserType} are caught:
     * {@code property} ({@value #MODE_PROP}) {@code page} or {@code native}
     * when given, else the page on Edge and SWT elsewhere.
     */
    static Mode mode(String property, String browserType) {
        if (property != null) {
            switch (property.trim().toLowerCase(Locale.ROOT)) {
                case "page": //$NON-NLS-1$
                    return Mode.PAGE;
                case "native": //$NON-NLS-1$
                    return Mode.NATIVE;
                default:
                    break;
            }
        }
        return "edge".equals(browserType) ? Mode.PAGE : Mode.NATIVE; //$NON-NLS-1$
    }

    /**
     * The window shortcuts of {@code application}: the single-key bindings of
     * the binding table {@value #WINDOW_BINDING_TABLE}, in model order; a
     * binding of several strokes or of a key the page cannot name is left out
     * (logged at DEBUG).
     */
    static List<KeySpec> windowKeys(MApplication application) {
        List<KeySpec> result = new ArrayList<>();
        if (application == null) {
            return result;
        }
        for (MBindingTable table : application.getBindingTables()) {
            if (!WINDOW_BINDING_TABLE.equals(table.getElementId())) {
                continue;
            }
            for (MKeyBinding binding : table.getBindings()) {
                MCommand command = binding.getCommand();
                String commandId = command == null ? null : command.getElementId();
                KeySpec spec = commandId == null ? null : spec(binding.getKeySequence(), commandId);
                if (spec == null) {
                    LOGGER.debug("Window shortcut '{}' not forwarded from web pages", binding.getKeySequence()); //$NON-NLS-1$
                } else {
                    result.add(spec);
                }
            }
        }
        return result;
    }

    /**
     * The shortcut of the key sequence {@code sequence} (e4 syntax, such as
     * {@code M1+B}) running {@code commandId}, or {@code null} for a sequence of
     * several strokes, an unparsable one or a key without a name in the page.
     */
    static KeySpec spec(String sequence, String commandId) {
        KeyStroke[] strokes;
        try {
            strokes = KeySequence.getInstance(sequence).getKeyStrokes();
        } catch (ParseException | RuntimeException e) {
            return null;
        }
        if (strokes.length != 1) {
            return null;
        }
        KeyStroke stroke = strokes[0];
        String key = jsKey(stroke.getNaturalKey());
        if (key == null) {
            return null;
        }
        int modifiers = stroke.getModifierKeys();
        return new KeySpec(sequence, (modifiers & SWT.CTRL) != 0, (modifiers & SWT.ALT) != 0,
                (modifiers & SWT.SHIFT) != 0, (modifiers & SWT.COMMAND) != 0, key, commandId);
    }

    /**
     * The key of a natural key of SWT as the page names it: the lower-case
     * character of a printable key, or the {@code KeyboardEvent.key} of a named
     * key; {@code null} otherwise.
     */
    static String jsKey(int naturalKey) {
        if (naturalKey >= SWT.F1 && naturalKey <= SWT.F20) {
            return "F" + (naturalKey - SWT.F1 + 1); //$NON-NLS-1$
        }
        switch (naturalKey) {
            case SWT.ARROW_UP:
                return "ArrowUp"; //$NON-NLS-1$
            case SWT.ARROW_DOWN:
                return "ArrowDown"; //$NON-NLS-1$
            case SWT.ARROW_LEFT:
                return "ArrowLeft"; //$NON-NLS-1$
            case SWT.ARROW_RIGHT:
                return "ArrowRight"; //$NON-NLS-1$
            case SWT.HOME:
                return "Home"; //$NON-NLS-1$
            case SWT.END:
                return "End"; //$NON-NLS-1$
            case SWT.PAGE_UP:
                return "PageUp"; //$NON-NLS-1$
            case SWT.PAGE_DOWN:
                return "PageDown"; //$NON-NLS-1$
            case SWT.INSERT:
                return "Insert"; //$NON-NLS-1$
            case SWT.DEL:
                return "Delete"; //$NON-NLS-1$
            case SWT.ESC:
                return "Escape"; //$NON-NLS-1$
            case SWT.CR:
                return "Enter"; //$NON-NLS-1$
            case SWT.TAB:
                return "Tab"; //$NON-NLS-1$
            case SWT.BS:
                return "Backspace"; //$NON-NLS-1$
            default:
                break;
        }
        if (naturalKey >= 0x20 && naturalKey <= 0x7e) {
            return String.valueOf((char) naturalKey).toLowerCase(Locale.ROOT);
        }
        return null;
    }

    /** The JSON of {@code window.__ipedKeyConfig} for {@code specs}. */
    static String keyConfig(List<KeySpec> specs) {
        StringBuilder json = new StringBuilder("["); //$NON-NLS-1$
        for (int i = 0; i < specs.size(); i++) {
            KeySpec spec = specs.get(i);
            if (i > 0) {
                json.append(',');
            }
            json.append("{\"id\":").append(BrowserShims.json(spec.id())) //$NON-NLS-1$
                    .append(",\"ctrl\":").append(spec.ctrl()) //$NON-NLS-1$
                    .append(",\"alt\":").append(spec.alt()) //$NON-NLS-1$
                    .append(",\"shift\":").append(spec.shift()) //$NON-NLS-1$
                    .append(",\"meta\":").append(spec.meta()) //$NON-NLS-1$
                    .append(",\"key\":").append(BrowserShims.json(spec.key())).append('}'); //$NON-NLS-1$
        }
        return json.append(']').toString();
    }
}
