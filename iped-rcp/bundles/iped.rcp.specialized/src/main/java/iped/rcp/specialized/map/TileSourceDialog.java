package iped.rcp.specialized.map;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

import iped.rcp.core.geo.GeoMarkerBatches;
import iped.rcp.core.geo.MapTileSettings;
import iped.rcp.core.geo.MapTileSettings.GeoConfig;
import iped.rcp.core.i18n.Messages;

/**
 * The dialog of the source of the map tiles (task T137; inventory MP-12): a
 * port, widget by widget, of the legacy {@code JMapOptionsPane}
 * ({@code JMapOptionsPane.java:74-384}), in JFace (FR-025: a dialog opened from
 * the toolbar of the map page follows the look of the system).
 *
 * <ul>
 * <li>The Google part on top: "Use GoogleMaps", the type of the maps (Hybrid,
 * Satellite, Roadmap, Terrain) and the key of the API, enabled only with
 * Google.</li>
 * <li>The Leaflet part below: "Use Leaflet", a choice in the list of the
 * sources of {@code GEOConfig.txt} ({@link MapTileSettings#geoConfig()}, in the
 * order of the legacy combo) or "Another URL", and the URL pattern, editable
 * only with "Another URL".</li>
 * <li>The rules of the legacy listeners: OK is disabled at first, and follows
 * the field of the choice (the key with Google, the pattern with Leaflet:
 * enabled when not empty); choosing in the list or in the types selects its
 * part; the dialog opens on the source of the map ({@link #config}): Google
 * with its type, a source of the list, or "Another URL" with its pattern, and
 * with nothing chosen when the map has no source.</li>
 * <li>The radios are the two button groups of the legacy dialog (Google or
 * Leaflet; the list or "Another URL"), which are not the two panes, so the panes
 * have no radio group of SWT: a click or an arrow key chooses, a click on the
 * chosen radio keeps it, Tab passes by all of them, and the focus chooses
 * nothing (task T270, {@link #wireRadio}).</li>
 * <li>Enter in the field of the pattern keeps it for "Another URL", which gives
 * it back when chosen again, also in the next dialogs (the legacy
 * {@code rbOutraCache}), and the dialog stays open: it does not press OK there
 * (task T270). Elsewhere Enter presses OK and Esc cancels, as in every dialog
 * of JFace.</li>
 * <li>OK saves the choice in the files of the legacy map
 * ({@link MapTileSettings#save}: the URL and, with Google, the key) and gives
 * the URL ({@link #url()}): with Google, the URL of the legacy dialog
 * ({@link MapTileSettings#googleUrl}). Cancel gives {@code null}.</li>
 * </ul>
 * The texts are the ones of the legacy dialog (catalog {@code iped-geo-messages});
 * the buttons are the OK and Cancel of JFace, where the legacy dialog wrote
 * "Ok" and "Cancel" in every language (divergence DV-133 (a)). Not resizable,
 * as the legacy dialog.
 *
 * <p>
 * UI thread.
 */
public final class TileSourceDialog extends Dialog {

    /** SWTBot widget id key. */
    public static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key"; //$NON-NLS-1$

    /** SWTBot ids of the widgets. */
    public static final String GOOGLE_ID = "iped.rcp.specialized.map.tiles.google"; //$NON-NLS-1$
    public static final String GOOGLE_TYPE_ID = "iped.rcp.specialized.map.tiles.googleType"; //$NON-NLS-1$
    public static final String GOOGLE_KEY_ID = "iped.rcp.specialized.map.tiles.googleKey"; //$NON-NLS-1$
    public static final String LEAFLET_ID = "iped.rcp.specialized.map.tiles.leaflet"; //$NON-NLS-1$
    public static final String LIST_ID = "iped.rcp.specialized.map.tiles.list"; //$NON-NLS-1$
    public static final String SOURCES_ID = "iped.rcp.specialized.map.tiles.sources"; //$NON-NLS-1$
    public static final String OTHER_ID = "iped.rcp.specialized.map.tiles.other"; //$NON-NLS-1$
    public static final String URL_ID = "iped.rcp.specialized.map.tiles.url"; //$NON-NLS-1$

    /** What the radios choose. */
    private enum Choice {
        /** No source: a map without one opens the dialog so. */
        NONE,
        /** "Use GoogleMaps". */
        GOOGLE,
        /** "Use Leaflet" and the list of the sources. */
        LIST,
        /** "Use Leaflet" and "Another URL". */
        OTHER
    }

    /**
     * The pattern confirmed with Enter, which "Another URL" gives back (legacy
     * {@code rbOutraCache}); static, as the legacy dialog is one for the
     * process. UI thread.
     */
    private static String otherCache = ""; //$NON-NLS-1$

    private final GeoConfig config;
    private final String current;
    private final List<String> names = new ArrayList<>();

    private Button google;
    private Combo googleType;
    private Text googleKey;
    private Button leaflet;
    private Button list;
    private Combo sources;
    private Button other;
    private Text url;
    private Choice choice = Choice.NONE;
    private boolean okEnabled;
    private String chosen;

    /**
     * A dialog over the sources of {@code config}, opened on {@code current}
     * (the URL of the source of the map, or {@code null}: nothing chosen).
     */
    public TileSourceDialog(Shell parent, GeoConfig config, String current) {
        super(parent);
        this.config = config == null ? GeoConfig.empty() : config;
        this.current = current;
        for (Map.Entry<String, String> source : this.config.sources().entrySet()) {
            names.add(source.getKey());
        }
    }

    /** The URL chosen with OK, or {@code null} (canceled). */
    public String url() {
        return chosen;
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText(text("JMapOptionsPane.title")); //$NON-NLS-1$
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        GridLayout layout = (GridLayout) area.getLayout();
        layout.verticalSpacing = 10;

        // Google: "Use GoogleMaps", the type and the key (legacy paneGoogle, NORTH)
        Composite paneGoogle = new Composite(area, SWT.NO_RADIO_GROUP);
        paneGoogle.setLayout(new GridLayout(1, false));
        paneGoogle.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));
        google = radio(paneGoogle, text("JMapOptionsPane.UseGoogleMaps"), GOOGLE_ID); //$NON-NLS-1$
        googleType = new Combo(paneGoogle, SWT.READ_ONLY);
        for (String type : MapTileSettings.GOOGLE_MAP_TYPES) {
            googleType.add(type);
        }
        googleType.select(0);
        googleType.setData(SWTBOT_KEY, GOOGLE_TYPE_ID);
        googleType.setLayoutData(indented());
        Label keyLabel = new Label(paneGoogle, SWT.NONE);
        keyLabel.setText(text("JMapOptionsPane.GoogleApiKeyLabel")); //$NON-NLS-1$
        keyLabel.setLayoutData(indented());
        googleKey = new Text(paneGoogle, SWT.BORDER | SWT.SINGLE);
        googleKey.setText(MapTileSettings.googleKey());
        googleKey.setData(SWTBOT_KEY, GOOGLE_KEY_ID);
        GridData keyData = indented();
        keyData.widthHint = 320;
        googleKey.setLayoutData(keyData);
        googleKey.setEnabled(false);

        // Leaflet: "Use Leaflet", the list or another URL, and the pattern (legacy paneLeaflet, CENTER)
        Composite paneLeaflet = new Composite(area, SWT.NO_RADIO_GROUP);
        paneLeaflet.setLayout(new GridLayout(2, false));
        paneLeaflet.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));
        leaflet = radio(paneLeaflet, text("JMapOptionsPane.UseLeaflet"), LEAFLET_ID); //$NON-NLS-1$
        leaflet.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        list = radio(paneLeaflet, "", LIST_ID); //$NON-NLS-1$
        list.setLayoutData(indentedSpan(1));
        sources = new Combo(paneLeaflet, SWT.READ_ONLY);
        for (String name : names) {
            sources.add(name);
        }
        if (!names.isEmpty()) {
            sources.select(0);
        }
        sources.setData(SWTBOT_KEY, SOURCES_ID);
        sources.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        other = radio(paneLeaflet, text("JMapOptionsPane.AnotherURL"), OTHER_ID); //$NON-NLS-1$
        other.setLayoutData(indentedSpan(2));
        Label urlLabel = new Label(paneLeaflet, SWT.NONE);
        urlLabel.setText(text("JMapOptionsPane.UrlPatternLabel")); //$NON-NLS-1$
        urlLabel.setLayoutData(indentedSpan(2));
        url = new Text(paneLeaflet, SWT.BORDER | SWT.SINGLE);
        url.setData(SWTBOT_KEY, URL_ID);
        GridData urlData = indentedSpan(2);
        urlData.widthHint = 320;
        url.setLayoutData(urlData);
        url.setEnabled(false);
        // Tab goes to each radio: as items of the pane, only one of them would take it
        paneLeaflet.setTabList(new Control[] { leaflet, list, sources, other, url });

        wire();
        return area;
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent) {
        super.createButtonsForButtonBar(parent);
        // the legacy dialog starts with OK disabled; config() may enable it
        setOk(okEnabled);
    }

    @Override
    public void create() {
        super.create();
        if (current != null && !current.isEmpty()) {
            config(current);
            // the first focus goes to the choice; without one, to the first radio, which it does not choose
            chosenRadio().setFocus();
        }
    }

    /** The legacy listeners of the dialog. */
    private void wire() {
        googleKey.addModifyListener(event -> {
            if (googleKey.getText().isEmpty()) {
                setOk(false);
            } else if (!okEnabled) {
                setOk(true);
            }
        });
        url.addModifyListener(event -> {
            if (url.getText().isEmpty()) {
                setOk(false);
            } else if (!okEnabled) {
                setOk(true);
            }
        });
        // Enter in the pattern keeps it for "Another URL" (legacy rbOutraCache) and stops there: the field gets the
        // key, and the default button of JFace does not
        url.addListener(SWT.Traverse, event -> {
            if (event.detail == SWT.TRAVERSE_RETURN) {
                event.doit = false;
            }
        });
        url.addListener(SWT.DefaultSelection, event -> otherCache = url.getText());
        wireRadio(google, leaflet);
        wireRadio(leaflet, google);
        wireRadio(list, other);
        wireRadio(other, list);
        googleType.addListener(SWT.Selection, event -> {
            google.setEnabled(true);
            chooseGoogle();
        });
        sources.addListener(SWT.Selection, event -> {
            url.setText(selectedSourceUrl());
            chooseList();
        });
    }

    /**
     * The rules of a radio of a legacy button group, whose other radio is
     * {@code partner}: a click chooses it, an arrow key goes to the partner and
     * chooses it, and nothing else changes the choice. A click on the chosen
     * radio keeps the choice and what was typed, except that "Use Leaflet"
     * chooses the list at every click ({@code JMapOptionsPane.java:176-181}).
     *
     * <p>
     * The choice is the one of the dialog ({@link #choice}), which the radios
     * only show, because the platform changes the radio too:
     * <ul>
     * <li>Windows clicks an unselected radio that takes the focus, at the
     * opening of the dialog and with Tab, and SWT, in a parent without radio
     * group, toggles a radio at each click. The choice is shown again as soon as
     * the radio has the focus, before SWT delivers the selection event of that
     * click, which then changes nothing. GTK only gives the focus.</li>
     * <li>The same toggle unselects the chosen radio at a second click.</li>
     * </ul>
     */
    private void wireRadio(Button radio, Button partner) {
        radio.addListener(SWT.FocusIn, event -> showChoice());
        radio.addListener(SWT.Selection, event -> {
            boolean wasChosen = isChosen(radio);
            boolean clicked = radio.getSelection() != wasChosen;
            showChoice();
            if (clicked && (!wasChosen || radio == leaflet)) {
                choose(radio);
            }
        });
        radio.addListener(SWT.Traverse, event -> {
            if (event.detail == SWT.TRAVERSE_ARROW_NEXT || event.detail == SWT.TRAVERSE_ARROW_PREVIOUS) {
                if (!isChosen(partner)) {
                    choose(partner);
                }
                partner.setFocus();
                // done: SWT moves the focus no further
                event.detail = SWT.TRAVERSE_NONE;
                event.doit = true;
            }
        });
    }

    private boolean isChosen(Button radio) {
        if (radio == leaflet) {
            return choice == Choice.LIST || choice == Choice.OTHER;
        }
        return radio == chosenRadio();
    }

    /** The radio of the choice, or {@code null} without one. */
    private Button chosenRadio() {
        return switch (choice) {
            case GOOGLE -> google;
            case LIST -> list;
            case OTHER -> other;
            case NONE -> null;
        };
    }

    /** Selects the radios of the choice, and only them. */
    private void showChoice() {
        for (Button radio : List.of(google, leaflet, list, other)) {
            radio.setSelection(isChosen(radio));
        }
    }

    /** Chooses what {@code radio} stands for; "Use Leaflet", the list. */
    private void choose(Button radio) {
        if (radio == google) {
            chooseGoogle();
        } else if (radio == other) {
            chooseOther();
        } else {
            chooseList();
        }
    }

    /** Google chosen: no source of Leaflet, the key editable, OK by the key. */
    private void chooseGoogle() {
        setChoice(Choice.GOOGLE);
        url.setEnabled(false);
        url.setText(""); //$NON-NLS-1$
        googleKey.setEnabled(true);
        setOk(!googleKey.getText().trim().isEmpty());
    }

    /** A source of the list: its URL, not editable; OK enabled (legacy, also with an empty list). */
    private void chooseList() {
        setChoice(Choice.LIST);
        googleKey.setEnabled(false);
        url.setEnabled(false);
        url.setText(selectedSourceUrl());
        setOk(true);
    }

    /** Another URL: the pattern editable, with what was confirmed there before. */
    private void chooseOther() {
        setChoice(Choice.OTHER);
        googleKey.setEnabled(false);
        url.setEnabled(true);
        url.setText(otherCache);
        if (otherCache.isEmpty()) {
            setOk(false);
        }
    }

    private void setChoice(Choice next) {
        choice = next;
        showChoice();
    }

    /**
     * The dialog on the source {@code tilesUrl} (legacy {@code config}): Google
     * with the type its URL names, else the source of the list with that URL,
     * else "Another URL" with it.
     */
    void config(String tilesUrl) {
        if (tilesUrl.contains(MapTileSettings.GOOGLE_MARK)) {
            url.setText(""); //$NON-NLS-1$
            for (int i = 0; i < googleType.getItemCount(); i++) {
                if (tilesUrl.contains(googleType.getItem(i).toLowerCase(Locale.ROOT))) {
                    googleType.select(i);
                }
            }
            chooseGoogle();
            return;
        }
        int index = -1;
        for (int i = 0; i < names.size(); i++) {
            if (tilesUrl.equals(config.sources().get(names.get(i)))) {
                index = i;
                break;
            }
        }
        if (index >= 0) {
            sources.select(index);
            url.setText(selectedSourceUrl());
            chooseList();
        } else {
            chooseOther();
            url.setText(tilesUrl);
        }
    }

    @Override
    protected void okPressed() {
        String key = googleKey.getText();
        if (choice == Choice.GOOGLE) {
            String type = googleType.getItem(Math.max(0, googleType.getSelectionIndex()));
            chosen = MapTileSettings.googleUrl(type, key);
            MapTileSettings.save(chosen, key);
        } else {
            chosen = url.getText();
            MapTileSettings.save(chosen, null);
        }
        super.okPressed();
    }

    @Override
    protected void cancelPressed() {
        chosen = null;
        super.cancelPressed();
    }

    @Override
    protected boolean isResizable() {
        return false;
    }

    private String selectedSourceUrl() {
        int index = sources.getSelectionIndex();
        if (index < 0 || index >= names.size()) {
            return ""; //$NON-NLS-1$
        }
        String source = config.sources().get(names.get(index));
        return source == null ? "" : source; //$NON-NLS-1$
    }

    private void setOk(boolean enabled) {
        okEnabled = enabled;
        Button ok = getButton(IDialogConstants.OK_ID);
        if (ok != null && !ok.isDisposed()) {
            ok.setEnabled(enabled);
        }
    }

    private static Button radio(Composite parent, String label, String id) {
        Button button = new Button(parent, SWT.RADIO);
        button.setText(label);
        button.setData(SWTBOT_KEY, id);
        return button;
    }

    private static GridData indented() {
        GridData data = new GridData(SWT.FILL, SWT.CENTER, true, false);
        data.horizontalIndent = 10;
        return data;
    }

    private static GridData indentedSpan(int span) {
        GridData data = new GridData(SWT.FILL, SWT.CENTER, true, false, span, 1);
        data.horizontalIndent = 10;
        return data;
    }

    private static String text(String key) {
        return Messages.getString(GeoMarkerBatches.GEO_BUNDLE, key);
    }
}
