package iped.rcp.core.geo;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.configuration.IConfigurationDirectory;
import iped.engine.config.ConfigurationManager;
import iped.utils.UTF8Properties;

/**
 * The source of the tiles of the map (task T137; inventory MP-04 and MP-12):
 * the last choice of the user, kept in the files of the legacy map, the
 * sources of the configuration of the case ({@code GEOConfig.txt}), and what
 * the page and the network rules of the map read from a choice
 * ({@link TileSource}).
 *
 * <h2>Files</h2>
 * The same files and formats as the legacy {@code JMapOptionsPane}
 * ({@code :386-487}), per user, never per case: the URL of the last source in
 * the first line of {@code ~/.iped/last_tileserver.txt} ({@link #savedUrl}: a
 * line of up to two characters is no choice) and the last key of the Google
 * Maps API in the first line of {@code ~/.iped/googleApi.key}
 * ({@link #googleKey}), both read and written in UTF-8, each line ended by a
 * line feed ({@link #save}: the key only with a source of Google, as the
 * legacy saves it). Unlike the legacy, reading creates no empty file. The
 * system properties {@value #TILE_SERVER_FILE_PROP} and
 * {@value #GOOGLE_KEY_FILE_PROP} replace the files (the test harnesses point
 * them into {@code target/}: no test reads or writes the {@code ~/.iped} of the
 * user).
 *
 * <h2>Choice of the first display</h2>
 * The map starts with the saved source, else the default of the configuration
 * ({@code tileServerUrlPattern} of {@code GEOConfig.txt}), else asks for one
 * (the dialog of the tiles opens by itself; {@link #initialUrl}, legacy
 * {@code AppMapPanel.updateMap}, {@code :232-247}).
 *
 * <h2>Network</h2>
 * The network of the map is the exception that task T137 (2/2) designs to the
 * dead proxy of the {@code Browser} (decision of the user of 2026-12-14,
 * option (c) of the row "T128 (rede do WebView2)"): {@link TileSource} gives it
 * the template of the URL of the tiles, the hosts it names and the pattern of
 * the URLs it makes, and, for a source of Google, the type and the key. This
 * class opens no connection.
 *
 * <p>
 * No toolkit; small files, read and written on any thread.
 */
public final class MapTileSettings {

    private static final Logger LOGGER = LoggerFactory.getLogger(MapTileSettings.class);

    /** System property naming the file of the last source of tiles instead of {@code ~/.iped/last_tileserver.txt}. */
    public static final String TILE_SERVER_FILE_PROP = "iped.rcp.map.tileserver.file"; //$NON-NLS-1$

    /** System property naming the file of the key of the Google Maps API instead of {@code ~/.iped/googleApi.key}. */
    public static final String GOOGLE_KEY_FILE_PROP = "iped.rcp.map.googlekey.file"; //$NON-NLS-1$

    /** Name of the file of the last source of tiles, in the {@code .iped} folder of the user's home. */
    public static final String TILE_SERVER_FILE_NAME = "last_tileserver.txt"; //$NON-NLS-1$

    /** Name of the file of the key of the Google Maps API, in the {@code .iped} folder of the user's home. */
    public static final String GOOGLE_KEY_FILE_NAME = "googleApi.key"; //$NON-NLS-1$

    /** What marks a source of Google in its URL (the legacy test, {@code JMapOptionsPane.java:343}). */
    public static final String GOOGLE_MARK = "googleapis"; //$NON-NLS-1$

    /**
     * The types of the maps of Google, in the order of the legacy combo
     * ({@code JMapOptionsPane.java:205-209}).
     */
    public static final List<String> GOOGLE_MAP_TYPES = List.of("Hybrid", "Satellite", "Roadmap", "Terrain"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$

    /** The name of the configuration of the tile sources (legacy {@code MapPanelConfig.GEO_CONFIG_FILE}). */
    public static final String GEO_CONFIG_FILE = "GEOConfig.txt"; //$NON-NLS-1$

    /** The key of the default source in {@value #GEO_CONFIG_FILE}. */
    public static final String DEFAULT_URL_KEY = "tileServerUrlPattern"; //$NON-NLS-1$

    /** The start of the URL of a source of Google (legacy {@code JMapOptionsPane.java:379}). */
    private static final String GOOGLE_URL = "https://maps.googleapis.com/maps/api/js?mapType="; //$NON-NLS-1$

    /** The shortest line of the file of the last source that is a choice (legacy {@code :437}). */
    private static final int MIN_URL_LENGTH = 3;

    /** A placeholder of a template of tiles: {@code {x}} or {@code ${x}}. */
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$?\\{[^{}]*\\}"); //$NON-NLS-1$

    /**
     * What a placeholder of the host may stand for: part of one label run,
     * without {@code /}, {@code ?}, {@code #}, {@code @} nor {@code :}, so that
     * it never adds a user, a port or a path to the URL (the rule of the
     * allow-list of the upstream map, PR #3036).
     */
    static final String HOST_PLACEHOLDER_VALUE = "[^/?#@:]*"; //$NON-NLS-1$

    /**
     * What a placeholder of the path may stand for: part of one segment,
     * without {@code /}, {@code ?} nor {@code #}; an {@code @} stays possible
     * there, where it names no user (the {@code {r}} of Leaflet is {@code @2x}
     * on a high-density screen).
     */
    static final String PATH_PLACEHOLDER_VALUE = "[^/?#]*"; //$NON-NLS-1$

    private MapTileSettings() {
    }

    /** {@value #TILE_SERVER_FILE_PROP}, else {@code <user.home>/.iped/last_tileserver.txt}. */
    public static Path tileServerFile() {
        return file(TILE_SERVER_FILE_PROP, TILE_SERVER_FILE_NAME);
    }

    /** {@value #GOOGLE_KEY_FILE_PROP}, else {@code <user.home>/.iped/googleApi.key}. */
    public static Path googleKeyFile() {
        return file(GOOGLE_KEY_FILE_PROP, GOOGLE_KEY_FILE_NAME);
    }

    private static Path file(String property, String name) {
        String override = System.getProperty(property);
        if (override != null && !override.isBlank()) {
            return Path.of(override.trim());
        }
        return Path.of(System.getProperty("user.home"), ".iped", name); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * The URL of the last source of tiles the user chose, or {@code null}
     * when there is none: no file, an empty file or a first line of up to two
     * characters (legacy {@code getSavedTilesSourceURL}, {@code :429-446}).
     */
    public static String savedUrl() {
        String line = firstLine(tileServerFile());
        return line == null || line.length() < MIN_URL_LENGTH ? null : line;
    }

    /**
     * The last key of the Google Maps API the user typed, or {@code ""} when
     * there is none (legacy {@code getGoogleAPIKey}, {@code :410-427}).
     */
    public static String googleKey() {
        String line = firstLine(googleKeyFile());
        return line == null ? "" : line; //$NON-NLS-1$
    }

    /**
     * Saves the choice of the dialog of the tiles, as the legacy dialog does
     * once accepted ({@code JMapOptionsPane.java:468-484}): {@code url} in the
     * file of the last source and, when {@code googleKey} is not {@code null}
     * (a source of Google), the key in its file, each followed by a line feed.
     * A file that cannot be written is logged, and the choice still holds for
     * the session (the legacy skips it).
     */
    public static void save(String url, String googleKey) {
        write(tileServerFile(), url == null ? "" : url); //$NON-NLS-1$
        if (googleKey != null) {
            write(googleKeyFile(), googleKey);
        }
    }

    /**
     * The URL of a source of Google of type {@code mapType} (one of
     * {@link #GOOGLE_MAP_TYPES}) with the key {@code key}, as the legacy dialog
     * makes it ({@code JMapOptionsPane.java:379}).
     */
    public static String googleUrl(String mapType, String key) {
        return GOOGLE_URL + mapType.toLowerCase(Locale.ROOT) + "&key=" + (key == null ? "" : key.trim()); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * The source of the first display of the map: the saved one
     * ({@link #savedUrl}), else the default of the configuration
     * ({@link GeoConfig#defaultUrl}); {@code null} when there is neither, and
     * the dialog of the tiles opens by itself.
     */
    public static String initialUrl(GeoConfig config) {
        String saved = savedUrl();
        if (saved != null) {
            return saved;
        }
        return config == null ? null : config.defaultUrl();
    }

    /**
     * The sources of tiles of a configuration ({@code GEOConfig.txt}): the
     * default and the named ones, in the order the legacy combo lists them
     * (the iteration of the legacy {@code HashMap},
     * {@code JMapOptionsPane.java:163-171}).
     *
     * @param defaultUrl the default source ({@code tileServerUrlPattern}), or
     *                   {@code null}
     * @param sources    the named sources, name to URL
     */
    public record GeoConfig(String defaultUrl, Map<String, String> sources) {

        public GeoConfig {
            sources = Collections.unmodifiableMap(new LinkedHashMap<>(sources));
        }

        /** No configuration: no default and no named source. */
        public static GeoConfig empty() {
            return new GeoConfig(null, Map.of());
        }

        /** The name of the named source of {@code url}, or {@code null}. */
        public String nameOf(String url) {
            for (Map.Entry<String, String> source : sources.entrySet()) {
                if (source.getValue() != null && source.getValue().equals(url)) {
                    return source.getKey();
                }
            }
            return null;
        }
    }

    /**
     * The sources of tiles of the configuration of the engine: the
     * {@value #GEO_CONFIG_FILE} of the configuration of the open case (the
     * configuration of the process is the one of the first case it opened,
     * iped-rcp/CLAUDE.md §4.3); empty without a configuration or when it
     * cannot be read (logged).
     */
    public static GeoConfig geoConfig() {
        ConfigurationManager manager = ConfigurationManager.get();
        if (manager == null || manager.getConfigurationDirectory() == null) {
            return GeoConfig.empty();
        }
        return geoConfig(manager.getConfigurationDirectory());
    }

    /**
     * The sources of tiles of the {@value #GEO_CONFIG_FILE} files of
     * {@code directory}, read as the legacy {@code MapPanelConfig} reads them
     * ({@code MapPanelConfig.java:39-78}, loaded by {@code AppMapPanel.java:140-147}),
     * without its class (the {@code iped-geo} module is a legacy UI module,
     * iped-rcp/CLAUDE.md §4.2): every file of that name the directory finds,
     * in its order, loaded into one {@link UTF8Properties} (the key ends at the
     * first {@code =}, both sides trimmed); the default is the last non-empty
     * {@value #DEFAULT_URL_KEY}, and the named sources are every other key, put
     * into a {@link HashMap} in the order of the keys of the properties, as the
     * legacy combo lists them.
     */
    public static GeoConfig geoConfig(IConfigurationDirectory directory) {
        UTF8Properties properties = new UTF8Properties();
        String defaultUrl = null;
        Map<String, String> sources = new HashMap<>();
        try {
            for (Path resource : directory.lookUpResource(path -> path.endsWith(GEO_CONFIG_FILE))) {
                properties.load(resource.toFile());
                String value = properties.getProperty(DEFAULT_URL_KEY);
                if (value != null && !value.trim().isEmpty()) {
                    defaultUrl = value.trim();
                }
                for (Object key : properties.keySet()) {
                    if (!DEFAULT_URL_KEY.equals(key.toString())) {
                        sources.put(key.toString(), properties.getProperty(key.toString()));
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not read the sources of tiles of {}", GEO_CONFIG_FILE, e); //$NON-NLS-1$
            return GeoConfig.empty();
        }
        return new GeoConfig(defaultUrl, sources);
    }

    /**
     * A source of tiles, by its URL: a template of tiles for Leaflet
     * ({@code {s}}, {@code {z}}, {@code {x}}, {@code {y}}, {@code {quad}} and
     * the like) or the URL of a source of Google
     * ({@link #googleUrl}).
     *
     * @param url the URL as the files and the dialog keep it
     */
    public record TileSource(String url) {

        public TileSource {
            if (url == null || url.isBlank()) {
                throw new IllegalArgumentException("A source of tiles has a URL"); //$NON-NLS-1$
            }
        }

        /** Whether it is a source of Google: its URL names {@value MapTileSettings#GOOGLE_MARK}. */
        public boolean isGoogle() {
            return url.contains(GOOGLE_MARK);
        }

        /**
         * Whether the source gives images of satellites or aerial photographs,
         * recognized by its URL ({@code imagery}, {@code satellite} or
         * {@code aerial}, in any case; the {@code Esri_WorldImagery} of the
         * legacy {@code GEOConfig.txt}): in the dark theme of the map they keep
         * their colors, without the inversion filter of the other tiles (user
         * decision DS-06(c) of 2026-12-08, divergence DV-90). The Bing source of
         * the legacy configuration ({@code r{s}.ortho.tiles.virtualearth.net/tiles/r{quad}})
         * is a road map ({@code r}), not one of them.
         */
        public boolean isSatelliteImagery() {
            String lower = url.toLowerCase(Locale.ROOT);
            return lower.contains("imagery") || lower.contains("satellite") || lower.contains("aerial"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }

        /**
         * Whether the template names a user (user information before the host,
         * {@code user:password@host}): the map fetches no tile of such a source,
         * since it would send the credential (task T137, the network exception
         * of the map).
         */
        public boolean hasUserInfo() {
            int scheme = url.indexOf("://"); //$NON-NLS-1$
            if (scheme < 0) {
                return false;
            }
            for (int i = scheme + 3; i < url.length(); i++) {
                char c = url.charAt(i);
                if (c == '@') {
                    return true;
                }
                if (c == '/' || c == '?' || c == '#') {
                    return false;
                }
            }
            return false;
        }

        /** The scheme of the template in lower case ({@code http}, {@code https}...), or {@code null}. */
        public String scheme() {
            int scheme = url.indexOf("://"); //$NON-NLS-1$
            return scheme <= 0 ? null : url.substring(0, scheme).toLowerCase(Locale.ROOT);
        }

        /**
         * The type of the maps of Google the page asks for, as the page picks
         * it from the URL ({@code main.html:142-151}): {@code hybrid},
         * {@code terrain}, {@code satellite}, else {@code roadmap};
         * {@code null} for another source.
         */
        public String googleMapType() {
            if (!isGoogle()) {
                return null;
            }
            for (String type : List.of("hybrid", "terrain", "satellite")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                if (url.contains(type)) {
                    return type;
                }
            }
            return "roadmap"; //$NON-NLS-1$
        }

        /**
         * The key of the Google Maps API of a source of Google (the value of
         * its {@code key} parameter, {@code ""} without one); {@code null} for
         * another source.
         */
        public String googleKey() {
            if (!isGoogle()) {
                return null;
            }
            int start = url.indexOf("key="); //$NON-NLS-1$
            if (start < 0) {
                return ""; //$NON-NLS-1$
            }
            String key = url.substring(start + "key=".length()); //$NON-NLS-1$
            int end = key.indexOf('&');
            return end < 0 ? key : key.substring(0, end);
        }

        /**
         * The host of the template, its placeholders kept (for example
         * {@code {s}.tile.openstreetmap.org}), or {@code null} when the URL
         * names none.
         */
        public String host() {
            int scheme = url.indexOf("://"); //$NON-NLS-1$
            if (scheme < 0) {
                return null;
            }
            int start = scheme + 3;
            int end = start;
            while (end < url.length() && "/?#".indexOf(url.charAt(end)) < 0) { //$NON-NLS-1$
                end++;
            }
            String authority = url.substring(start, end);
            int user = authority.lastIndexOf('@');
            if (user >= 0) {
                authority = authority.substring(user + 1);
            }
            int port = authority.lastIndexOf(':');
            if (port >= 0 && authority.indexOf(']') < port) {
                authority = authority.substring(0, port);
            }
            return authority.isEmpty() ? null : authority;
        }

        /**
         * The pattern of the URLs of the tiles of the template: the literal
         * text of the template, each placeholder standing for part of one
         * label run in the host ({@value MapTileSettings#HOST_PLACEHOLDER_VALUE})
         * or of one segment in the path
         * ({@value MapTileSettings#PATH_PLACEHOLDER_VALUE}), so that no value
         * adds a user, a port or a path; the whole URL must match.
         */
        public Pattern urlPattern() {
            int scheme = url.indexOf("://"); //$NON-NLS-1$
            int pathStart = url.length();
            if (scheme >= 0) {
                for (int i = scheme + 3; i < url.length(); i++) {
                    if ("/?#".indexOf(url.charAt(i)) >= 0) { //$NON-NLS-1$
                        pathStart = i;
                        break;
                    }
                }
            }
            StringBuilder regex = new StringBuilder();
            Matcher placeholder = PLACEHOLDER.matcher(url);
            int last = 0;
            while (placeholder.find()) {
                regex.append(Pattern.quote(url.substring(last, placeholder.start())));
                regex.append(placeholder.start() < pathStart ? HOST_PLACEHOLDER_VALUE : PATH_PLACEHOLDER_VALUE);
                last = placeholder.end();
            }
            regex.append(Pattern.quote(url.substring(last)));
            return Pattern.compile(regex.toString());
        }
    }

    /** The first line of {@code file}, or {@code null} without the file, a line or a readable file. */
    private static String firstLine(Path file) {
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            return reader.readLine();
        } catch (NoSuchFileException e) {
            return null;
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Could not read {}", file, e); //$NON-NLS-1$
            return null;
        }
    }

    private static void write(Path file, String line) {
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            try (BufferedWriter writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                writer.write(line + "\n"); //$NON-NLS-1$
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not save {}", file, e); //$NON-NLS-1$
        }
    }
}
