package iped.rcp.app;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.MalformedURLException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.eclipse.core.runtime.URIUtil;
import org.eclipse.osgi.service.datalocation.Location;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.InvalidSyntaxException;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Workspace areas of the e4 persisted state (tasks T043, T089 and T202,
 * FR-017, research R5, data-model {@code WorkspaceState}).
 *
 * <p>
 * The e4 persisted state ({@code workbench.xmi} — part arrangement, sash
 * weights, window geometry) lives in the OSGi instance area, outside the case:
 * layout never travels with the case (read-only media safe, forensic artifact
 * untouched — Principle IV).
 *
 * <p>
 * Which area a boot uses, and validates (T202): the area of an explicit
 * {@code -data} (tests, the tycho-surefire harness, power users), with or
 * without a case, or else the default area of the product,
 * {@code ~/.iped/ui-workspaces/default/} ({@code -Dosgi.instance.area.default}
 * of {@code iped-ui.product}). The {@code -data} values {@code @none} and
 * {@code @noDefault} name no folder and e4 persists no state with them, so
 * nothing is validated then. No other area is read, moved or rewritten. The
 * per-case area of T043, {@code ~/.iped/ui-workspaces/<case-id>/}, where
 * {@code case-id} is derived from the canonical case path(s)
 * ({@link #resolveWorkspaceDir}), is not applied: it waits for the user's
 * decision on divergence DV-12 (task T203, {@link #PER_CASE_AREA}), and until
 * then a case boot without {@code -data} stays on the default area, like a
 * boot without a case.
 *
 * <p>
 * Where the area comes from: {@code E4Application.createE4Workbench}
 * (org.eclipse.e4.ui.workbench.swt 0.17.400) invokes the lifecycle's
 * {@code @PostContextCreate} first and only then {@code loadApplicationModel},
 * which calls {@code getURL()} on the instance Location, publishes it in the
 * context ({@code E4Workbench.INSTANCE_LOCATION}) and loads the persisted
 * model; the workspace lock ({@code checkInstanceLocation}) comes after that,
 * in {@code start}. So the lifecycle finds the Location in the OSGi service
 * registry ({@link #findInstanceLocation()}), never in the context, and decides
 * the area without calling {@code getURL()} on a Location that is not set:
 * Equinox's {@code BasicLocation.getURL()} (3.20) would fix it on its default,
 * and a fixed location can no longer be set. A Location that is set holds the
 * area of {@code -data}; one that is not set stands for its default
 * ({@code getDefault()}, built from {@code osgi.instance.area.default}). Only
 * without a Location do the system properties decide: {@code osgi.instance.area}
 * (where Equinox keeps the {@code -data} area) before
 * {@code osgi.instance.area.default}.
 *
 * <p>
 * State hygiene (silent reset, never a boot failure): a corrupted
 * {@code workbench.xmi} or a layout-version stamp different from
 * {@link #LAYOUT_VERSION} moves the state aside ({@code .bak}) so the
 * workbench boots the default layout from {@code Application.e4xmi} —
 * equivalent to {@code -clearPersistedState} for that area only. Bump
 * {@link #LAYOUT_VERSION} whenever {@code Application.e4xmi} changes
 * incompatibly (persisted models always win over the static model, so new
 * static elements would otherwise never reach existing workspaces).
 */
public final class WorkspaceLocationResolver {

    /** Override of the workspace root folder (tests/harness). */
    public static final String WORKSPACE_ROOT_PROP = "iped.rcp.workspace.root";

    /**
     * System property of the instance area: Equinox keeps the {@code -data}
     * area here, as a {@code file:} URL, once the instance location is set.
     */
    public static final String INSTANCE_AREA_PROP = Location.INSTANCE_AREA_TYPE;

    /**
     * System property of the default instance area ({@code iped-ui.product}:
     * {@code @user.home/.iped/ui-workspaces/default}; Equinox rewrites it as a
     * {@code file:} URL when the framework starts).
     */
    public static final String INSTANCE_AREA_DEFAULT_PROP = Location.INSTANCE_AREA_TYPE + ".default";

    /**
     * Generation of the static application model. Bump on incompatible
     * {@code Application.e4xmi} changes; existing workspaces reset silently.
     * Version 2: main menu + commands/keybindings (T044/T046).
     * Version 3: top toolbar with New/Open Case items.
     * Version 4: toolbar items switched to icons (iconURI).
     * Version 5: content viewer split into separate Preview/Text/Metadata/Hex
     * top-level parts (replaces the single combined Viewer part).
     * Version 6: "Hits" (text occurrences) part added to the bottom stack.
     * Version 7: File ▸ Recent Cases submenu (dynamic menu contribution) and
     * its separator.
     * Version 8: bottom trim bar with the status line (item count of the
     * active result set, T150).
     * Version 9: the default arrangement of the main perspective kept as a
     * model snippet, which "Restore layout" of the results context menu puts
     * the parts back in (T153); the persisted models without it are reset.
     * Version 10: the graph part removed — decision DS-08, no graph in this
     * release (T206); the persisted models and their snippet of the default
     * arrangement still list it, and its class is gone. In the same generation
     * (wave 5, no release in between, decision of 2026-12-08 to join the bumps
     * of one wave), the View ▸ "Clear browser data on exit" check item (T208)
     * and the Help ▸ Help menu item with its command and handler (T127).
     */
    public static final String LAYOUT_VERSION = "10";

    /** Outcome of {@link #validateOrResetState(Path)}. */
    public enum StateCheck {
        /** No persisted state yet (first launch on this area). */
        FRESH,
        /** Persisted state present and usable. */
        COMPATIBLE,
        /** workbench.xmi was unreadable and has been moved aside. */
        RESET_CORRUPTED,
        /** State written by another layout generation; moved aside. */
        RESET_INCOMPATIBLE
    }

    /** Where a validated workspace area came from (T202). */
    public enum AreaOrigin {
        /**
         * The instance Location is set and has no default: the area of an
         * explicit {@code -data} (Equinox builds such a Location without a
         * default).
         */
        DATA_ARGUMENT(true, "the instance Location, set by -data"),
        /**
         * The instance Location is set and has a default: code that ran before
         * the lifecycle fixed or set it, without {@code -data}.
         */
        LOCATION_SET(false, "the instance Location, set before the lifecycle"),
        /**
         * The instance Location is not set (no {@code -data}): its default,
         * built from {@code osgi.instance.area.default}.
         */
        LOCATION_DEFAULT(false, "the default of the instance Location"),
        /**
         * No instance Location: the {@code osgi.instance.area} system property,
         * or the {@code -data} argument of the launcher command line when
         * Equinox cleared the property ({@code -data @none}); the log line
         * names both, since the seam only receives the value.
         */
        INSTANCE_AREA_PROPERTY(true,
                INSTANCE_AREA_PROP + " or the -data argument of the launcher, without an instance Location"),
        /**
         * No instance Location and no {@code osgi.instance.area}: the
         * {@code osgi.instance.area.default} system property.
         */
        INSTANCE_AREA_DEFAULT_PROPERTY(false, INSTANCE_AREA_DEFAULT_PROP + ", without an instance Location");

        private final boolean dataArgument;
        private final String source;

        AreaOrigin(boolean dataArgument, String source) {
            this.dataArgument = dataArgument;
            this.source = source;
        }

        /** Whether the area is the one of an explicit {@code -data}. */
        public boolean isDataArgument() {
            return dataArgument;
        }

        /** Where the area came from, as the log line says it. */
        public String source() {
            return source;
        }
    }

    /**
     * A workspace area that a boot validated (T202): the folder, where it came
     * from and the outcome of the validation.
     */
    public record AreaValidation(Path area, AreaOrigin origin, StateCheck state) {

        /** The line the resolver logs (INFO) for this validation. */
        public String logLine() {
            String what;
            if (origin.isDataArgument()) {
                what = "Explicit -data " + area + " kept";
            } else if (origin == AreaOrigin.LOCATION_SET) {
                what = "Workspace area " + area + " kept";
            } else {
                what = "Default workspace area: " + area;
            }
            return what + " (state: " + state + "; from " + origin.source() + ")";
        }
    }

    /**
     * Whether a case boot without {@code -data} moves the instance area to the
     * per-case area of T043 ({@link #resolveWorkspaceDir}). Off: the per-case
     * area waits for the user's decision on divergence DV-12 (task T203).
     * Approved, T203 turns it on; refused, T203 removes it with the per-case
     * branch of {@link #applyTo} and {@link #resolveWorkspaceDir}. Until then a
     * case boot validates and keeps the area a boot without a case uses (T202).
     */
    private static final boolean PER_CASE_AREA = false;

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkspaceLocationResolver.class);

    private static final String DEFAULT_ROOT = ".iped/ui-workspaces";
    private static final String WORKBENCH_XMI = ".metadata/.plugins/org.eclipse.e4.workbench/workbench.xmi";
    private static final String VERSION_STAMP = ".metadata/.plugins/iped.rcp.app/layout.version";
    private static final int CASE_ID_HASH_CHARS = 16;
    private static final int CASE_ID_NAME_CHARS = 24;

    /** {@code -data} values that name no folder (Equinox {@code EquinoxLocations}). */
    private static final String NO_AREA = "@none";
    private static final String NO_DEFAULT_AREA = "@noDefault";

    /** Tokens Equinox expands at the start of an area value. */
    private static final String USER_HOME_TOKEN = "@user.home";
    private static final String USER_DIR_TOKEN = "@user.dir";

    /** The launcher command line, one argument a line ({@code org.eclipse.equinox.launcher.Main}). */
    private static final String LAUNCHER_COMMANDS_PROP = "eclipse.commands";
    private static final String DATA_ARG = "-data";

    /** The validation of this boot ({@link #bootValidation()}). */
    private static volatile AreaValidation bootValidation;

    private WorkspaceLocationResolver() {
    }

    /**
     * Case boot (T043, T202): validates the workspace area this boot uses and
     * keeps it. An explicit {@code -data} wins, as the rule of T043 says, and
     * its area is the one validated; without {@code -data} the boot stays on
     * the default area, like a boot without a case, because the per-case area
     * waits for DV-12 (T203, {@link #PER_CASE_AREA}). The instance Location
     * comes from {@link #findInstanceLocation()}; the outcome, from
     * {@link #bootValidation()}.
     *
     * @return {@code true} when the per-case area was applied (never until
     *         T203); {@code false} when the boot keeps the area it validated
     */
    public static boolean applyTo(List<Path> casePaths) {
        Location location = findInstanceLocation();
        if (location == null || location.isSet() || !PER_CASE_AREA) {
            if (location != null && !location.isSet()) {
                LOGGER.debug("Case boot without -data: the per-case workspace area waits for DV-12 (T203);"
                        + " the default area is kept");
            }
            keepAreaInUse(location);
            return false;
        }
        try {
            Path workspace = resolveWorkspaceDir(casePaths);
            Files.createDirectories(workspace);
            StateCheck check = validateOrResetState(workspace);
            if (!location.set(workspace.toUri().toURL(), false)) {
                LOGGER.warn("Instance location rejected {}; default workspace area kept", workspace);
                return false;
            }
            LOGGER.info("Workspace area: {} (state: {})", workspace, check);
            return true;
        } catch (Exception e) {
            // never fail the boot over layout state — worst case the default
            // area is used and the layout starts fresh
            LOGGER.error("Could not apply per-case workspace area; using default", e);
            return false;
        }
    }

    /**
     * Boot without a case (feature 005, T089, T202): validates the workspace
     * area this boot uses — the area of an explicit {@code -data}, or else the
     * default area — and keeps it. Never sets the instance location.
     *
     * @return the area validated and where it came from; empty when the boot
     *         uses no folder ({@code -data @none} or {@code @noDefault}) or none
     *         could be resolved (boot proceeds untouched)
     */
    public static Optional<AreaValidation> validateBootArea() {
        return keepAreaInUse(findInstanceLocation());
    }

    /**
     * The workspace area this boot validated: the outcome of {@link #applyTo}
     * or {@link #validateBootArea()}, which the lifecycle runs once; empty
     * before them or when the boot uses no folder. {@link #validateAreaInUse}
     * does not change it.
     */
    public static Optional<AreaValidation> bootValidation() {
        return Optional.ofNullable(bootValidation);
    }

    /**
     * The instance Location of the framework, found in the OSGi service
     * registry by {@link Location#INSTANCE_FILTER} (T202): at
     * {@code @PostContextCreate} the e4 context does not hold it yet
     * ({@code E4Application.loadApplicationModel} publishes it after the
     * lifecycle). Its {@code getURL()} is not called here: without
     * {@code -data} that would fix the location on its default. The service is
     * held for the life of this bundle, like the trackers of the e4 workbench
     * and of the runtime hold the same object.
     *
     * @return the instance Location, or {@code null} when the framework has
     *         none ({@code -data @none}) or the registry cannot be read
     */
    public static Location findInstanceLocation() {
        Bundle bundle = FrameworkUtil.getBundle(WorkspaceLocationResolver.class);
        BundleContext context = bundle == null ? null : bundle.getBundleContext();
        if (context == null) {
            LOGGER.warn("No bundle context to look up the instance Location");
            return null;
        }
        try {
            Collection<ServiceReference<Location>> references = context.getServiceReferences(Location.class,
                    Location.INSTANCE_FILTER);
            // a framework has one instance Location; the highest ranked otherwise
            return references.stream().max(Comparator.naturalOrder()).map(context::getService).orElse(null);
        } catch (InvalidSyntaxException | IllegalStateException e) {
            LOGGER.warn("Could not look up the instance Location", e);
            return null;
        }
    }

    /**
     * Validates the workspace area that a boot with this instance Location and
     * these system property values uses, and only it (T202). This is the seam
     * of {@code WorkspacePersistenceTest}: the test passes a Location of its
     * own, or none, so it never validates the instance area of the harness.
     * Which area:
     * <ul>
     * <li>a Location that is set: its value, the area of {@code -data}
     * ({@code getURL()} only reads a set location);</li>
     * <li>a Location that is not set: its default ({@code getDefault()}; never
     * {@code getURL()}, which would fix the location on it); without a default
     * ({@code -data @noDefault}), no folder;</li>
     * <li>no Location ({@code -data @none}, or the registry could not be read):
     * {@code instanceArea}, else {@code instanceAreaDefault}; the values
     * {@code @none} and {@code @noDefault} name no folder.</li>
     * </ul>
     * Nothing outside that area is read, moved or rewritten. The two instance
     * area properties are not read here (the caller passes their values); a
     * value that starts with {@code @user.home} or {@code @user.dir} is
     * expanded as Equinox expands it.
     *
     * @param location            the instance Location, or {@code null}
     * @param instanceArea        the value of {@code osgi.instance.area} (an
     *                            Equinox area: a {@code file:} URL, a path,
     *                            {@code @user.home/...}, {@code @none}...), or
     *                            the {@code -data} argument of the launcher
     *                            when Equinox cleared the property, or
     *                            {@code null}
     * @param instanceAreaDefault the value of {@code osgi.instance.area.default},
     *                            or {@code null}
     * @return the area validated, where it came from and the outcome; empty when
     *         there is no folder to validate
     */
    public static Optional<AreaValidation> validateAreaInUse(Location location, String instanceArea,
            String instanceAreaDefault) {
        AreaInUse inUse = areaInUse(location, instanceArea, instanceAreaDefault);
        if (inUse.folder() == null) {
            LOGGER.info("No workspace area validated: {}", inUse.reason());
            return Optional.empty();
        }
        Path area = inUse.folder().toPath();
        AreaValidation validation = new AreaValidation(area, inUse.origin(), validateOrResetState(area));
        LOGGER.info("{}", validation.logLine());
        return Optional.of(validation);
    }

    private static Optional<AreaValidation> keepAreaInUse(Location location) {
        Optional<AreaValidation> validation = validateAreaInUse(location, instanceAreaValue(),
                System.getProperty(INSTANCE_AREA_DEFAULT_PROP));
        bootValidation = validation.orElse(null);
        return validation;
    }

    /** The folder a boot uses, where it came from, or why there is none. */
    private record AreaInUse(File folder, AreaOrigin origin, String reason) {

        static AreaInUse of(File folder, AreaOrigin origin, String reasonWithoutFolder) {
            return folder != null ? new AreaInUse(folder, origin, null) : none(reasonWithoutFolder);
        }

        static AreaInUse none(String reason) {
            return new AreaInUse(null, null, reason);
        }
    }

    private static AreaInUse areaInUse(Location location, String instanceArea, String instanceAreaDefault) {
        if (location != null) {
            if (location.isSet()) {
                // getURL() only reads a set location; Equinox builds the
                // location of -data without a default
                AreaOrigin origin = location.getDefault() == null ? AreaOrigin.DATA_ARGUMENT : AreaOrigin.LOCATION_SET;
                URL url = location.getURL();
                return AreaInUse.of(folderOf(url), origin, "the instance area " + url + " is not a local folder");
            }
            URL defaultUrl = location.getDefault();
            if (defaultUrl == null) {
                return AreaInUse.none("the instance Location has neither a value nor a default (-data "
                        + NO_DEFAULT_AREA + "), so e4 persists no state");
            }
            return AreaInUse.of(folderOf(defaultUrl), AreaOrigin.LOCATION_DEFAULT,
                    "the default instance area " + defaultUrl + " is not a local folder");
        }
        if (instanceArea != null && !instanceArea.isBlank()) {
            return fromAreaValue(instanceArea, AreaOrigin.INSTANCE_AREA_PROPERTY);
        }
        if (instanceAreaDefault != null && !instanceAreaDefault.isBlank()) {
            return fromAreaValue(instanceAreaDefault, AreaOrigin.INSTANCE_AREA_DEFAULT_PROPERTY);
        }
        return AreaInUse.none("there is no instance Location, and neither " + INSTANCE_AREA_PROP + " nor "
                + INSTANCE_AREA_DEFAULT_PROP + " is set");
    }

    private static AreaInUse fromAreaValue(String value, AreaOrigin origin) {
        String area = value.trim();
        if (NO_AREA.equalsIgnoreCase(area) || NO_DEFAULT_AREA.equalsIgnoreCase(area)) {
            return AreaInUse.none("the instance area is " + area + " (" + origin.source()
                    + "), not a folder, so e4 persists no state");
        }
        return AreaInUse.of(folderOfAreaValue(area), origin, "the instance area " + area + " (" + origin.source()
                + ") is not a local folder");
    }

    /**
     * The value of {@code osgi.instance.area} the boot passes to
     * {@link #validateAreaInUse}. Equinox clears the property for
     * {@code -data @none} and {@code @noDefault} ({@code EquinoxLocations}), so
     * then the {@code -data} argument of the launcher command line, which keeps
     * the special value: without it, a boot with {@code -data @none} would fall
     * back to the default area, which it does not use.
     */
    private static String instanceAreaValue() {
        String value = System.getProperty(INSTANCE_AREA_PROP);
        if (value != null && !value.isBlank()) {
            return value;
        }
        return dataArgument(System.getProperty(LAUNCHER_COMMANDS_PROP));
    }

    /** The value of the last {@code -data} of a launcher command line, or {@code null}. */
    private static String dataArgument(String commands) {
        if (commands == null) {
            return null;
        }
        String[] args = commands.split("\\R");
        String value = null;
        for (int i = 0; i + 1 < args.length; i++) {
            if (DATA_ARG.equalsIgnoreCase(args[i].trim())) {
                value = args[i + 1].trim();
            }
        }
        return value;
    }

    /**
     * Parses an Equinox area value into a folder: a {@code file:} URL, a
     * path, or a path starting with the {@code @user.home}/{@code @user.dir}
     * tokens (expanded as Equinox does); a Windows {@code /C:/...} path is
     * de-slashed. Returns {@code null} for a URL that is not a local file.
     */
    private static File folderOfAreaValue(String area) {
        String path = area;
        if (path.startsWith(USER_HOME_TOKEN)) {
            path = System.getProperty("user.home") + path.substring(USER_HOME_TOKEN.length());
        } else if (path.startsWith(USER_DIR_TOKEN)) {
            path = System.getProperty("user.dir") + path.substring(USER_DIR_TOKEN.length());
        } else if (path.regionMatches(true, 0, "file:", 0, "file:".length())) {
            try {
                return folderOf(new URL(path));
            } catch (MalformedURLException e) {
                path = path.substring("file:".length());
            }
        } else if (hasUrlScheme(path)) {
            return null;
        }
        return new File(dropSlashBeforeDrive(path));
    }

    /**
     * Whether a value starts with a URL scheme of two or more characters (a
     * Windows drive letter is one character).
     */
    private static boolean hasUrlScheme(String value) {
        int colon = value.indexOf(':');
        if (colon < 2) {
            return false;
        }
        for (int i = 0; i < colon; i++) {
            char c = value.charAt(i);
            boolean schemeChar = i == 0 ? Character.isLetter(c)
                    : Character.isLetterOrDigit(c) || c == '+' || c == '-' || c == '.';
            if (!schemeChar) {
                return false;
            }
        }
        return true;
    }

    /**
     * The local folder of a {@code file:} URL, converted as the e4
     * {@code ResourceHandler} converts the instance area it reads
     * {@code workbench.xmi} from (Equinox keeps raw, unencoded file URLs).
     */
    private static File folderOf(URL url) {
        if (url == null || !"file".equalsIgnoreCase(url.getProtocol())) {
            return null;
        }
        try {
            return new File(URIUtil.toURI(url));
        } catch (URISyntaxException | IllegalArgumentException e) {
            return new File(dropSlashBeforeDrive(url.getPath()));
        }
    }

    private static String dropSlashBeforeDrive(String path) {
        if (path.length() > 2 && path.charAt(0) == '/' && path.charAt(2) == ':') {
            return path.substring(1); // /C:/... on Windows
        }
        return path;
    }

    /**
     * The per-case workspace folder: {@code <root>/<name>-<hash>} where
     * {@code root} is {@code ~/.iped/ui-workspaces} (overridable via
     * {@link #WORKSPACE_ROOT_PROP}), {@code name} is the sanitized first case
     * folder name (plus {@code +N} for multicase) and {@code hash} the first
     * {@value #CASE_ID_HASH_CHARS} hex chars of the SHA-256 over the sorted
     * canonical case paths — stable, order-insensitive and collision-safe.
     */
    public static Path resolveWorkspaceDir(List<Path> casePaths) {
        if (casePaths == null || casePaths.isEmpty()) {
            throw new IllegalArgumentException("at least one case path is required");
        }
        // the whole id (hash AND readable prefix) must be order-insensitive:
        // sort the paths by their canonical key first
        List<Path> ordered = new ArrayList<>(casePaths);
        ordered.sort(java.util.Comparator.comparing(WorkspaceLocationResolver::canonicalKey));
        List<String> canonical = new ArrayList<>(ordered.size());
        for (Path casePath : ordered) {
            canonical.add(canonicalKey(casePath));
        }

        String hash = sha256Hex(String.join("\n", canonical)).substring(0, CASE_ID_HASH_CHARS);
        Path first = ordered.get(0);
        String name = sanitize(first.getFileName() != null ? first.getFileName().toString() : first.toString());
        if (ordered.size() > 1) {
            name += "+" + (ordered.size() - 1);
        }
        return workspaceRoot().resolve(name + "-" + hash);
    }

    /** The {@code workbench.xmi} location inside a workspace area. */
    public static Path workbenchXmi(Path workspaceDir) {
        return workspaceDir.resolve(WORKBENCH_XMI);
    }

    /** The layout-version stamp location inside a workspace area. */
    public static Path layoutVersionStamp(Path workspaceDir) {
        return workspaceDir.resolve(VERSION_STAMP);
    }

    /**
     * Validates the persisted state of a workspace area, resetting it (move
     * aside + restamp) when corrupted or written by another layout
     * generation. Always leaves the area stamped with {@link #LAYOUT_VERSION}.
     * Never throws: I/O hiccups degrade to a best-effort reset.
     */
    public static StateCheck validateOrResetState(Path workspaceDir) {
        Path xmi = workbenchXmi(workspaceDir);
        Path stamp = layoutVersionStamp(workspaceDir);
        try {
            if (!Files.exists(xmi)) {
                // no persisted state: FRESH only the first time on this
                // area — once stamped with the current generation, later
                // boots without state are plain compatible boots
                String version = Files.exists(stamp) ? Files.readString(stamp, StandardCharsets.UTF_8).trim()
                        : null;
                if (LAYOUT_VERSION.equals(version)) {
                    return StateCheck.COMPATIBLE;
                }
                writeStamp(stamp);
                return StateCheck.FRESH;
            }
            String version = Files.exists(stamp) ? Files.readString(stamp, StandardCharsets.UTF_8).trim() : null;
            if (!LAYOUT_VERSION.equals(version)) {
                LOGGER.warn("Workspace layout generation '{}' != '{}' in {}; resetting to the default layout",
                        version, LAYOUT_VERSION, workspaceDir);
                moveAside(xmi);
                writeStamp(stamp);
                return StateCheck.RESET_INCOMPATIBLE;
            }
            if (!isWellFormedXml(xmi)) {
                LOGGER.warn("Corrupted workbench.xmi at {}; resetting to the default layout", xmi);
                moveAside(xmi);
                writeStamp(stamp);
                return StateCheck.RESET_CORRUPTED;
            }
            return StateCheck.COMPATIBLE;
        } catch (IOException e) {
            LOGGER.warn("Workspace state validation failed; resetting to the default layout", e);
            try {
                moveAside(xmi);
                writeStamp(stamp);
            } catch (IOException suppressed) {
                e.addSuppressed(suppressed);
                LOGGER.error("Workspace state reset also failed; boot proceeds", e);
            }
            return StateCheck.RESET_CORRUPTED;
        }
    }

    // ------------------------------------------------------------------

    private static Path workspaceRoot() {
        String override = System.getProperty(WORKSPACE_ROOT_PROP);
        if (override != null && !override.isBlank()) {
            return Path.of(override);
        }
        return Path.of(System.getProperty("user.home")).resolve(DEFAULT_ROOT);
    }

    private static String canonicalKey(Path casePath) {
        Path normalized;
        try {
            // resolves links and on-disk name casing when the case exists
            normalized = casePath.toRealPath();
        } catch (IOException e) {
            normalized = casePath.toAbsolutePath().normalize();
        }
        String key = normalized.toString();
        // Windows paths are case-insensitive (H:\ vs h:\ must not fork state)
        return File.separatorChar == '\\' ? key.toLowerCase(java.util.Locale.ROOT) : key;
    }

    private static String sanitize(String name) {
        StringBuilder safe = new StringBuilder(Math.min(name.length(), CASE_ID_NAME_CHARS));
        for (int i = 0; i < name.length() && safe.length() < CASE_ID_NAME_CHARS; i++) {
            char c = name.charAt(i);
            safe.append(Character.isLetterOrDigit(c) || c == '.' || c == '_' || c == '-' ? c : '_');
        }
        return safe.isEmpty() ? "case" : safe.toString();
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static boolean isWellFormedXml(Path file) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            try (InputStream in = Files.newInputStream(file)) {
                factory.newDocumentBuilder().parse(in);
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void moveAside(Path xmi) throws IOException {
        if (Files.exists(xmi)) {
            Files.move(xmi, xmi.resolveSibling(xmi.getFileName() + ".bak"), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void writeStamp(Path stamp) throws IOException {
        Files.createDirectories(stamp.getParent());
        Files.writeString(stamp, LAYOUT_VERSION, StandardCharsets.UTF_8);
    }
}
