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
 * part; "Another URL" gives back the pattern typed there and confirmed with
 * Enter before (the legacy {@code rbOutraCache}); the dialog opens on the
 * source of the map ({@link #config}): Google with its type, a source of the
 * list, or "Another URL" with its pattern.</li>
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
    private String otherCache = ""; //$NON-NLS-1$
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
        // Enter in the pattern keeps it for "Another URL" (legacy rbOutraCache)
        url.addListener(SWT.DefaultSelection, event -> otherCache = url.getText());
        leaflet.addListener(SWT.Selection, event -> {
            if (leaflet.getSelection()) {
                chooseLeaflet();
                chooseList();
            }
        });
        google.addListener(SWT.Selection, event -> {
            if (google.getSelection()) {
                chooseGoogle();
            }
        });
        googleType.addListener(SWT.Selection, event -> {
            google.setEnabled(true);
            chooseGoogle();
        });
        sources.addListener(SWT.Selection, event -> {
            url.setText(selectedSourceUrl());
            chooseList();
        });
        list.addListener(SWT.Selection, event -> {
            if (list.getSelection()) {
                chooseList();
            }
        });
        other.addListener(SWT.Selection, event -> {
            if (other.getSelection()) {
                chooseOther();
            }
        });
    }

    /** Google chosen: no source of Leaflet, the key editable, OK by the key. */
    private void chooseGoogle() {
        google.setSelection(true);
        leaflet.setSelection(false);
        list.setSelection(false);
        other.setSelection(false);
        url.setEnabled(false);
        url.setText(""); //$NON-NLS-1$
        googleKey.setEnabled(true);
        setOk(!googleKey.getText().trim().isEmpty());
    }

    /** Leaflet chosen: the key no longer editable. */
    private void chooseLeaflet() {
        leaflet.setSelection(true);
        google.setSelection(false);
        googleKey.setEnabled(false);
    }

    /** A source of the list: its URL, not editable; OK enabled (legacy, also with an empty list). */
    private void chooseList() {
        chooseLeaflet();
        list.setSelection(true);
        other.setSelection(false);
        url.setEnabled(false);
        url.setText(selectedSourceUrl());
        setOk(true);
    }

    /** Another URL: the pattern editable, with what was confirmed there before. */
    private void chooseOther() {
        chooseLeaflet();
        other.setSelection(true);
        list.setSelection(false);
        url.setEnabled(true);
        url.setText(otherCache);
        if (otherCache.isEmpty()) {
            setOk(false);
        }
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
            chooseLeaflet();
            other.setSelection(true);
            list.setSelection(false);
            url.setEnabled(true);
            url.setText(tilesUrl);
        }
    }

    @Override
    protected void okPressed() {
        String key = googleKey.getText();
        if (google.getSelection()) {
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
