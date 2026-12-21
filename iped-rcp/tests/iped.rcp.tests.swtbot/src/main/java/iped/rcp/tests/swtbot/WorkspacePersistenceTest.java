package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import org.eclipse.core.runtime.Platform;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.MUILabel;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.IModelResourceHandler;
import org.eclipse.e4.ui.workbench.modeling.EModelService;
import org.eclipse.osgi.service.datalocation.Location;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.junit.AfterClass;
import org.junit.Test;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

import iped.rcp.app.WorkspaceLocationResolver;
import iped.rcp.app.WorkspaceLocationResolver.AreaOrigin;
import iped.rcp.app.WorkspaceLocationResolver.AreaValidation;
import iped.rcp.app.WorkspaceLocationResolver.StateCheck;

/**
 * Workspace persistence and restoration test (task T042, US5, FR-017,
 * SC-005). Covers the {@link WorkspaceLocationResolver} contract (T043):
 *
 * <ul>
 * <li>per-case workspace area under {@code ~/.iped/ui-workspaces/<case-id>}
 * with {@code case-id} stable, order-insensitive for multicase and distinct
 * per case path (research R5, data-model {@code WorkspaceState});</li>
 * <li>corrupted {@code workbench.xmi} or incompatible layout version reset
 * automatically to the default layout, never failing the boot — also the
 * state saved with the graph part, which left the model in generation 10
 * (T206);</li>
 * <li>the area each boot validates (T202): the one it really uses — the area
 * of an explicit {@code -data}, or else the default area —, never another,
 * and none for {@code -data @none}/{@code @noDefault}; and the harness boot
 * (a case and {@code -data}) found the instance Location in the service
 * registry and validated its own area;</li>
 * <li>live layout state persisted by the e4 mechanism into the resolved
 * area and restored on the next launch.</li>
 * </ul>
 *
 * <p>
 * The T202 legs drive {@link WorkspaceLocationResolver#validateAreaInUse} with
 * a Location of the test, or none, and the values of the two system
 * properties: the seam never reads the Location of the harness, which every
 * context can reach, so the legs never validate (or reset) the instance area
 * of the harness itself.
 *
 * <p>
 * Restart semantics under the tycho-surefire UI harness: the workbench boots
 * once per {@code mvn verify} invocation, so the cross-restart assertion uses
 * a marker-file protocol — the first run tags the window model, saves it
 * through the same {@link IModelResourceHandler} used at shutdown and records
 * the marker; the next run (same work area, no {@code clean}) asserts the tag
 * was restored into the LIVE model. A single CI run exercises the write leg
 * and the full restore evidence comes from two consecutive local runs plus
 * the manual smoke on the real product (parity inventory, SC-005).
 *
 * <p>
 * The true "corrupted state at boot" leg cannot be staged in-harness (the
 * workbench is already up when tests run); it is covered at the file level
 * here ({@link WorkspaceLocationResolver#validateOrResetState}) — exactly the
 * code path the lifecycle runs before the model loads.
 */
public class WorkspacePersistenceTest {

    /** Tag prefix used to mark the window model across restarts. */
    private static final String MARKER_TAG_PREFIX = "iped.rcp.test.t042.";

    /** Marker file (in the instance area) carrying uuid + layout version. */
    private static final String MARKER_FILE = "t042.marker";

    /**
     * A layout generation other than the current one: the stamp the File ▸
     * Recent Cases model wrote, found in a user's default area by the smokes
     * of the wave 3 integration (T089, T202).
     */
    private static final String OTHER_GENERATION = "7";

    /**
     * The last layout generation whose static model had the graph part: task
     * T206 removed it (decision DS-08) and bumped the generation.
     */
    private static final String LAST_GENERATION_WITH_THE_GRAPH = "9";

    /** The element id of the graph part. */
    private static final String GRAPH_PART_ID = "iped.rcp.specialized.part.graph";

    // ------------------------------------------------------------------
    // Resolver: per-case workspace area (T043, research R5)
    // ------------------------------------------------------------------

    @Test
    public void workspaceAreaIsStablePerCaseAndDistinctAcrossCases() throws Exception {
        Path caseA = Files.createTempDirectory("t042-caseA");
        Path caseB = Files.createTempDirectory("t042-caseB");
        try {
            Path wsA = WorkspaceLocationResolver.resolveWorkspaceDir(List.of(caseA));
            assertEquals("same case must always map to the same workspace", wsA,
                    WorkspaceLocationResolver.resolveWorkspaceDir(List.of(caseA)));

            Path wsB = WorkspaceLocationResolver.resolveWorkspaceDir(List.of(caseB));
            assertNotEquals("different cases must not share layout state", wsA, wsB);

            // multicase: order-insensitive identity, distinct from singles
            Path wsAB = WorkspaceLocationResolver.resolveWorkspaceDir(List.of(caseA, caseB));
            Path wsBA = WorkspaceLocationResolver.resolveWorkspaceDir(List.of(caseB, caseA));
            assertEquals("multicase id must not depend on argument order", wsAB, wsBA);
            assertNotEquals(wsA, wsAB);
            assertNotEquals(wsB, wsAB);
        } finally {
            Files.deleteIfExists(caseA);
            Files.deleteIfExists(caseB);
        }
    }

    @Test
    public void workspaceRootIsOverridableForTests() throws Exception {
        Path root = Files.createTempDirectory("t042-root");
        Path caseDir = Files.createTempDirectory("t042-case");
        System.setProperty(WorkspaceLocationResolver.WORKSPACE_ROOT_PROP, root.toString());
        try {
            Path ws = WorkspaceLocationResolver.resolveWorkspaceDir(List.of(caseDir));
            assertTrue("workspace must live under the configured root: " + ws,
                    ws.toAbsolutePath().startsWith(root.toAbsolutePath()));
        } finally {
            System.clearProperty(WorkspaceLocationResolver.WORKSPACE_ROOT_PROP);
            Files.deleteIfExists(caseDir);
            deleteTree(root);
        }
    }

    // ------------------------------------------------------------------
    // Corrupted / incompatible persisted state → silent reset (FR-017)
    // ------------------------------------------------------------------

    @Test
    public void freshWorkspacePassesValidationAndIsStamped() throws Exception {
        Path ws = Files.createTempDirectory("t042-fresh");
        try {
            assertEquals(StateCheck.FRESH, WorkspaceLocationResolver.validateOrResetState(ws));
            // second boot on the same untouched area: compatible, not reset
            assertEquals(StateCheck.COMPATIBLE, WorkspaceLocationResolver.validateOrResetState(ws));
        } finally {
            deleteTree(ws);
        }
    }

    @Test
    public void corruptedWorkbenchXmiIsResetToDefaultLayout() throws Exception {
        Path ws = Files.createTempDirectory("t042-corrupt");
        try {
            // a first boot stamps the area as current
            assertEquals(StateCheck.FRESH, WorkspaceLocationResolver.validateOrResetState(ws));

            Path xmi = WorkspaceLocationResolver.workbenchXmi(ws);
            Files.createDirectories(xmi.getParent());
            Files.writeString(xmi, "<application:Application truncated-by-a-crash", StandardCharsets.UTF_8);

            assertEquals(StateCheck.RESET_CORRUPTED, WorkspaceLocationResolver.validateOrResetState(ws));
            assertFalse("invalid workbench.xmi must be moved aside so e4 boots the default layout",
                    Files.exists(xmi));
            // the bad state is preserved for diagnostics, not lost
            assertTrue(Files.exists(xmi.resolveSibling(xmi.getFileName() + ".bak")));
            // and the next boot is a plain compatible one
            assertEquals(StateCheck.COMPATIBLE, WorkspaceLocationResolver.validateOrResetState(ws));
        } finally {
            deleteTree(ws);
        }
    }

    @Test
    public void incompatibleLayoutVersionIsReset() throws Exception {
        Path ws = Files.createTempDirectory("t042-version");
        try {
            assertEquals(StateCheck.FRESH, WorkspaceLocationResolver.validateOrResetState(ws));

            Path xmi = WorkspaceLocationResolver.workbenchXmi(ws);
            Files.createDirectories(xmi.getParent());
            Files.writeString(xmi, "<?xml version=\"1.0\"?><application/>", StandardCharsets.UTF_8);
            // simulate state written by an older/newer product generation
            Path stamp = WorkspaceLocationResolver.layoutVersionStamp(ws);
            Files.writeString(stamp, "0", StandardCharsets.UTF_8);

            assertEquals(StateCheck.RESET_INCOMPATIBLE, WorkspaceLocationResolver.validateOrResetState(ws));
            assertFalse(Files.exists(xmi));
            assertEquals(WorkspaceLocationResolver.LAYOUT_VERSION,
                    Files.readString(stamp, StandardCharsets.UTF_8).trim());
        } finally {
            deleteTree(ws);
        }
    }

    /**
     * T206 (decision DS-08): the graph part left the static model, which bumped
     * the layout generation. A workspace area saved by the generation before —
     * its {@code workbench.xmi} lists the graph part in the window and in the
     * snippet of the default arrangement (T153), whose class is gone — is
     * reset at boot: the state moves aside as it was ({@code .bak}), the area
     * gets the current stamp, and the workbench boots the
     * {@code Application.e4xmi} of the product, which has no graph part. The
     * next boot on the area is a plain compatible one.
     */
    @Test
    public void aStateSavedWithTheGraphPartIsResetByTheBump() throws Exception {
        assertNotEquals("T206 bumped the generation of the model with the graph part",
                LAST_GENERATION_WITH_THE_GRAPH, WorkspaceLocationResolver.LAYOUT_VERSION);
        Path ws = Files.createTempDirectory("t206-graph");
        try {
            Path xmi = WorkspaceLocationResolver.workbenchXmi(ws);
            Files.createDirectories(xmi.getParent());
            String graphPart = "<children xsi:type=\"basic:Part\" xmi:id=\"_partGraph\" elementId=\"" + GRAPH_PART_ID
                    + "\" contributionURI=\"bundleclass://iped.rcp.specialized/iped.rcp.specialized.parts.GraphPart\"/>";
            String saved = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                    + "<application:Application xmlns:application=\"http://www.eclipse.org/ui/2010/UIModel/application\""
                    + " xmlns:advanced=\"http://www.eclipse.org/ui/2010/UIModel/application/ui/advanced\""
                    + " xmlns:basic=\"http://www.eclipse.org/ui/2010/UIModel/application/ui/basic\""
                    + " xmlns:xmi=\"http://www.omg.org/XMI\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\""
                    + " elementId=\"iped.rcp.app.application\">\n"
                    + "  <children xsi:type=\"basic:TrimmedWindow\" elementId=\"iped.rcp.app.window.main\">\n    "
                    + graphPart + "\n  </children>\n"
                    + "  <snippets xsi:type=\"advanced:Perspective\" elementId=\"iped.rcp.app.perspective.main\">\n    "
                    + graphPart + "\n  </snippets>\n</application:Application>\n";
            Files.writeString(xmi, saved, StandardCharsets.UTF_8);
            Path stamp = WorkspaceLocationResolver.layoutVersionStamp(ws);
            Files.createDirectories(stamp.getParent());
            Files.writeString(stamp, LAST_GENERATION_WITH_THE_GRAPH, StandardCharsets.UTF_8);

            assertEquals(StateCheck.RESET_INCOMPATIBLE, WorkspaceLocationResolver.validateOrResetState(ws));
            assertFalse("the state with the graph part must leave the boot path", Files.exists(xmi));
            assertEquals("the state with the graph part is kept aside as it was", saved,
                    Files.readString(xmi.resolveSibling(xmi.getFileName() + ".bak"), StandardCharsets.UTF_8));
            assertEquals(WorkspaceLocationResolver.LAYOUT_VERSION,
                    Files.readString(stamp, StandardCharsets.UTF_8).trim());
            assertEquals(StateCheck.COMPATIBLE, WorkspaceLocationResolver.validateOrResetState(ws));

            // the model the reset boots
            Bundle app = FrameworkUtil.getBundle(WorkspaceLocationResolver.class);
            URL model = app.getEntry("Application.e4xmi");
            assertNotNull("the application bundle carries its Application.e4xmi", model);
            String staticModel;
            try (var in = model.openStream()) {
                staticModel = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            assertTrue("the static model has the main perspective", staticModel.contains("iped.rcp.app.perspective.main"));
            assertFalse("the static model has no graph part", staticModel.contains(GRAPH_PART_ID));
            assertFalse("the static model names no graph part class", staticModel.contains("parts.GraphPart"));
        } finally {
            deleteTree(ws);
        }
    }

    // ------------------------------------------------------------------
    // The area each boot validates: the one it uses, never another (T202)
    // ------------------------------------------------------------------

    /**
     * Without an instance Location, {@code osgi.instance.area} (where Equinox
     * keeps {@code -data}) comes before {@code osgi.instance.area.default}:
     * with both properties on folders holding a {@code workbench.xmi} of
     * another generation, only the first is reset, and the default area keeps
     * every file, byte and date. The properties are given back at the end.
     */
    @Test
    public void withoutTheLocationOnlyTheInstanceAreaPropertyIsValidated() throws Exception {
        Path dataArea = stageOtherGeneration("t202-data");
        Path defaultArea = stageOtherGeneration("t202-default");
        String savedArea = System.getProperty(WorkspaceLocationResolver.INSTANCE_AREA_PROP);
        String savedDefault = System.getProperty(WorkspaceLocationResolver.INSTANCE_AREA_DEFAULT_PROP);
        try {
            Map<String, String> defaultBefore = snapshot(defaultArea);
            // the form Equinox leaves in both properties once it built the
            // locations: a raw file: URL with a trailing slash
            System.setProperty(WorkspaceLocationResolver.INSTANCE_AREA_PROP, equinoxUrl(dataArea));
            System.setProperty(WorkspaceLocationResolver.INSTANCE_AREA_DEFAULT_PROP, equinoxUrl(defaultArea));

            AreaValidation validation = WorkspaceLocationResolver
                    .validateAreaInUse(null, System.getProperty(WorkspaceLocationResolver.INSTANCE_AREA_PROP),
                            System.getProperty(WorkspaceLocationResolver.INSTANCE_AREA_DEFAULT_PROP))
                    .orElseThrow(() -> new AssertionError("the osgi.instance.area folder was not validated"));

            assertSameFolder(dataArea, validation.area());
            assertEquals(AreaOrigin.INSTANCE_AREA_PROPERTY, validation.origin());
            assertEquals(StateCheck.RESET_INCOMPATIBLE, validation.state());
            assertTrue(validation.logLine(), validation.logLine().startsWith("Explicit -data " + validation.area()
                    + " kept (state: RESET_INCOMPATIBLE; from osgi.instance.area"));
            assertResetToTheCurrentGeneration(dataArea);
            assertEquals("the osgi.instance.area.default folder must stay as it was", defaultBefore,
                    snapshot(defaultArea));
        } finally {
            restoreProperty(WorkspaceLocationResolver.INSTANCE_AREA_PROP, savedArea);
            restoreProperty(WorkspaceLocationResolver.INSTANCE_AREA_DEFAULT_PROP, savedDefault);
            deleteTree(dataArea);
            deleteTree(defaultArea);
        }
    }

    /**
     * Without an instance Location and without {@code osgi.instance.area} (no
     * {@code -data}), the {@code osgi.instance.area.default} folder is the one
     * validated (the boot without a case of T089, from the property).
     */
    @Test
    public void withoutTheLocationAndDataTheDefaultAreaPropertyIsValidated() throws Exception {
        Path defaultArea = stageOtherGeneration("t202-default");
        try {
            AreaValidation validation = WorkspaceLocationResolver.validateAreaInUse(null, null, equinoxUrl(defaultArea))
                    .orElseThrow(() -> new AssertionError("the osgi.instance.area.default folder was not validated"));

            assertSameFolder(defaultArea, validation.area());
            assertEquals(AreaOrigin.INSTANCE_AREA_DEFAULT_PROPERTY, validation.origin());
            assertEquals(StateCheck.RESET_INCOMPATIBLE, validation.state());
            assertTrue(validation.logLine(), validation.logLine().startsWith("Default workspace area: "
                    + validation.area() + " (state: RESET_INCOMPATIBLE; from osgi.instance.area.default"));
            assertResetToTheCurrentGeneration(defaultArea);
        } finally {
            deleteTree(defaultArea);
        }
    }

    /**
     * A set Location (an explicit {@code -data}) is the area in use, before
     * any system property: its folder is reset, and the folders of both
     * properties stay as they were.
     */
    @Test
    public void aSetLocationIsTheDataAreaAndWinsOverTheProperties() throws Exception {
        Path dataArea = stageOtherGeneration("t202-data");
        Path areaProp = stageOtherGeneration("t202-areaprop");
        Path defaultProp = stageOtherGeneration("t202-defaultprop");
        try {
            Map<String, String> areaPropBefore = snapshot(areaProp);
            Map<String, String> defaultPropBefore = snapshot(defaultProp);
            // Equinox builds the location of -data without a default
            TestLocation location = new TestLocation(new URL(equinoxUrl(dataArea)), null);

            AreaValidation validation = WorkspaceLocationResolver
                    .validateAreaInUse(location, equinoxUrl(areaProp), equinoxUrl(defaultProp))
                    .orElseThrow(() -> new AssertionError("the -data area was not validated"));

            assertSameFolder(dataArea, validation.area());
            assertEquals(AreaOrigin.DATA_ARGUMENT, validation.origin());
            assertEquals(StateCheck.RESET_INCOMPATIBLE, validation.state());
            assertTrue(validation.logLine(), validation.logLine().startsWith("Explicit -data " + validation.area()
                    + " kept (state: RESET_INCOMPATIBLE; from the instance Location, set by -data)"));
            assertResetToTheCurrentGeneration(dataArea);
            assertEquals(areaPropBefore, snapshot(areaProp));
            assertEquals(defaultPropBefore, snapshot(defaultProp));
        } finally {
            deleteTree(dataArea);
            deleteTree(areaProp);
            deleteTree(defaultProp);
        }
    }

    /**
     * A Location that is not set (no {@code -data}) stands for its default,
     * which is validated without a single {@code getURL()} call: Equinox would
     * fix the location on its default there, and the per-case area of T203
     * could no longer be set. The property folders stay as they were.
     */
    @Test
    public void anUnsetLocationValidatesItsDefaultWithoutFixingIt() throws Exception {
        Path defaultArea = stageOtherGeneration("t202-default");
        Path areaProp = stageOtherGeneration("t202-areaprop");
        try {
            Map<String, String> areaPropBefore = snapshot(areaProp);
            TestLocation location = new TestLocation(null, new URL(equinoxUrl(defaultArea)));

            AreaValidation validation = WorkspaceLocationResolver
                    .validateAreaInUse(location, equinoxUrl(areaProp), equinoxUrl(areaProp))
                    .orElseThrow(() -> new AssertionError("the default area of the Location was not validated"));

            assertEquals("getURL() must not be called on a location that is not set", 0,
                    location.urlReadsWhileUnset());
            assertFalse("the location must stay unset", location.isSet());
            assertSameFolder(defaultArea, validation.area());
            assertEquals(AreaOrigin.LOCATION_DEFAULT, validation.origin());
            assertTrue(validation.logLine(), validation.logLine().startsWith("Default workspace area: "
                    + validation.area() + " (state: RESET_INCOMPATIBLE; from the default of the instance Location)"));
            assertResetToTheCurrentGeneration(defaultArea);
            assertEquals(areaPropBefore, snapshot(areaProp));
        } finally {
            deleteTree(defaultArea);
            deleteTree(areaProp);
        }
    }

    /**
     * {@code -data @noDefault} (a Location with neither a value nor a
     * default) and {@code -data @none} (no Location; Equinox clears
     * {@code osgi.instance.area} and the boot passes the argument) name no
     * folder: nothing is validated, and the default area stays as it was.
     */
    @Test
    public void theNoneAndNoDefaultDataValuesValidateNothing() throws Exception {
        Path defaultArea = stageOtherGeneration("t202-default");
        try {
            Map<String, String> before = snapshot(defaultArea);
            TestLocation noDefault = new TestLocation(null, null);

            assertEquals(Optional.empty(),
                    WorkspaceLocationResolver.validateAreaInUse(noDefault, null, equinoxUrl(defaultArea)));
            assertEquals(0, noDefault.urlReadsWhileUnset());
            assertEquals(Optional.empty(),
                    WorkspaceLocationResolver.validateAreaInUse(null, "@none", equinoxUrl(defaultArea)));
            assertEquals(Optional.empty(),
                    WorkspaceLocationResolver.validateAreaInUse(null, "@noDefault", equinoxUrl(defaultArea)));
            assertEquals("no area must be touched for -data @none/@noDefault", before, snapshot(defaultArea));
        } finally {
            deleteTree(defaultArea);
        }
    }

    /**
     * The harness boot (a case and {@code -data}): the resolver finds the
     * instance Location of the harness in the service registry (not in the e4
     * context, which gets it only after the lifecycle), and the boot validated
     * the {@code -data} area — the stamp of the current generation is there,
     * and the line it logged is {@code Explicit -data … kept}. A boot that
     * misses the Location takes its area from a property instead, so the
     * {@link AreaOrigin#DATA_ARGUMENT} origin also shows that no boot path
     * without the Location ran.
     */
    @Test
    public void theHarnessBootValidatedTheAreaOfItsDataArgument() throws Exception {
        Location harness = Platform.getInstanceLocation();
        assertNotNull("the harness must run with an instance Location", harness);
        Location found = WorkspaceLocationResolver.findInstanceLocation();
        assertSame("the resolver must find the instance Location of the harness", harness, found);
        assertTrue("the harness passes -data", found.isSet());
        File harnessArea = instanceArea();
        assertNotNull("harness must run with an instance area", harnessArea);

        AreaValidation boot = WorkspaceLocationResolver.bootValidation()
                .orElseThrow(() -> new AssertionError("the harness boot validated no workspace area"));
        assertEquals(AreaOrigin.DATA_ARGUMENT, boot.origin());
        assertSameFolder(harnessArea.toPath(), boot.area());
        assertEquals("the validation of the boot must have stamped the harness area",
                WorkspaceLocationResolver.LAYOUT_VERSION, Files.readString(
                        WorkspaceLocationResolver.layoutVersionStamp(boot.area()), StandardCharsets.UTF_8).trim());
        String line = boot.logLine();
        assertTrue(line, line.startsWith("Explicit -data " + boot.area() + " kept (state: "));
        assertTrue(line, line.endsWith("; from the instance Location, set by -data)"));
    }

    /** Removes a temporary folder of this class (best effort: a leftover only costs temp space). */
    private static void deleteTree(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    // still in use: left in the temp folder
                }
            });
        } catch (IOException | UncheckedIOException e) {
            // best effort
        }
    }

    // ------------------------------------------------------------------
    // Live persistence + restore across launches (SC-005)
    // ------------------------------------------------------------------

    @Test
    public void layoutStatePersistsAndIsRestoredAcrossLaunches() throws Exception {
        MWindow window = findMainWindow();
        assertNotNull("main window model not found", window);
        File instanceArea = instanceArea();
        assertNotNull("harness must run with an instance area", instanceArea);

        File markerFile = new File(instanceArea, MARKER_FILE);
        Properties marker = new Properties();
        if (markerFile.isFile()) {
            try (var in = Files.newInputStream(markerFile.toPath())) {
                marker.load(in);
            }
        }
        String previousUuid = marker.getProperty("uuid");
        String previousVersion = marker.getProperty("layoutVersion");
        // since T202 the harness boot validates its -data area: a state reset
        // there at boot was discarded on purpose and is not restored
        StateCheck bootState = WorkspaceLocationResolver.bootValidation().map(AreaValidation::state).orElse(null);
        boolean resetAtBoot = bootState == StateCheck.RESET_INCOMPATIBLE || bootState == StateCheck.RESET_CORRUPTED;

        if (previousUuid != null && WorkspaceLocationResolver.LAYOUT_VERSION.equals(previousVersion)
                && !resetAtBoot) {
            // RESTORE leg: a previous launch tagged the model and saved it —
            // the live model of THIS launch must carry the restored tag
            assertTrue("layout state from the previous launch was not restored (SC-005)",
                    window.getTags().contains(MARKER_TAG_PREFIX + previousUuid));
        }

        // WRITE leg (always): tag the window — model state, persisted exactly
        // like part stack arrangement/sash weights — and run the same save
        // path the workbench runs at shutdown
        String uuid = UUID.randomUUID().toString();
        IModelResourceHandler handler = window.getContext().get(MApplication.class).getContext()
                .get(IModelResourceHandler.class);
        assertNotNull("IModelResourceHandler must be available in the application context", handler);

        UIThreadRunnable.syncExec((VoidResult) () -> {
            window.getTags().removeIf(t -> t.startsWith(MARKER_TAG_PREFIX));
            window.getTags().add(MARKER_TAG_PREFIX + uuid);
            try {
                handler.save();
            } catch (IOException e) {
                throw new IllegalStateException("workbench model save failed", e);
            }
        });

        Path xmi = instanceArea.toPath()
                .resolve(".metadata/.plugins/org.eclipse.e4.workbench/workbench.xmi");
        assertTrue("workbench.xmi must be written into the instance area", Files.exists(xmi));
        String persisted = Files.readString(xmi, StandardCharsets.UTF_8);
        assertTrue("persisted model must contain the layout marker tag",
                persisted.contains(MARKER_TAG_PREFIX + uuid));

        marker.setProperty("uuid", uuid);
        marker.setProperty("layoutVersion", WorkspaceLocationResolver.LAYOUT_VERSION);
        try (var out = Files.newOutputStream(markerFile.toPath())) {
            marker.store(out, "T042 cross-launch layout restoration marker");
        }
    }

    // ------------------------------------------------------------------
    // SC-006 support: no raw !key! anywhere on the rendered model (T047)
    // ------------------------------------------------------------------

    @Test
    public void noRawI18nKeysOnWorkbenchSurfaces() {
        MWindow window = findMainWindow();
        assertNotNull(window);
        assertNoRawKey("window", window);

        EModelService modelService = window.getContext().get(EModelService.class);
        MApplication application = window.getContext().get(MApplication.class);
        for (MPart part : modelService.findElements(application, null, MPart.class, null)) {
            assertNoRawKey(part.getElementId(), part);
        }
    }

    private static void assertNoRawKey(String what, MUILabel labeled) {
        String label = labeled.getLabel();
        assertFalse("raw i18n key leaked into " + what + ": " + label,
                label != null && label.length() > 2 && label.startsWith("!") && label.endsWith("!"));
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    /** The MWindow of the main product window (renderer puts it in shell data). */
    private static MWindow findMainWindow() {
        return UIThreadRunnable.syncExec((Result<MWindow>) () -> {
            for (Shell shell : Display.getDefault().getShells()) {
                Object model = shell.getData("modelElement");
                if (model instanceof MWindow w) {
                    return w;
                }
            }
            return null;
        });
    }

    private static File instanceArea() {
        AtomicReference<File> dir = new AtomicReference<>();
        URL url = Platform.getInstanceLocation() != null ? Platform.getInstanceLocation().getURL() : null;
        if (url != null && "file".equals(url.getProtocol())) {
            String path = url.getPath();
            // file:/C:/... form on Windows
            if (path.length() > 2 && path.charAt(0) == '/' && path.charAt(2) == ':') {
                path = path.substring(1);
            }
            dir.set(new File(path));
        }
        return dir.get();
    }

    /**
     * A new temporary workspace area holding a well-formed {@code workbench.xmi}
     * stamped with {@link #OTHER_GENERATION}.
     */
    private static Path stageOtherGeneration(String prefix) throws IOException {
        Path area = Files.createTempDirectory(prefix);
        Path xmi = WorkspaceLocationResolver.workbenchXmi(area);
        Files.createDirectories(xmi.getParent());
        Files.writeString(xmi, "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<application:Application xmlns:application=\"http://www.eclipse.org/ui/2010/UIModel/application\""
                + " elementId=\"" + prefix + "\"/>", StandardCharsets.UTF_8);
        Path stamp = WorkspaceLocationResolver.layoutVersionStamp(area);
        Files.createDirectories(stamp.getParent());
        Files.writeString(stamp, OTHER_GENERATION, StandardCharsets.UTF_8);
        return area;
    }

    /** The other-generation state moved aside and the area stamped with the current generation. */
    private static void assertResetToTheCurrentGeneration(Path area) throws IOException {
        Path xmi = WorkspaceLocationResolver.workbenchXmi(area);
        assertFalse("the workbench.xmi of another generation must be moved aside", Files.exists(xmi));
        assertTrue("the workbench.xmi of another generation must be kept as .bak",
                Files.exists(xmi.resolveSibling(xmi.getFileName() + ".bak")));
        assertEquals(WorkspaceLocationResolver.LAYOUT_VERSION, Files.readString(
                WorkspaceLocationResolver.layoutVersionStamp(area), StandardCharsets.UTF_8).trim());
    }

    /**
     * Every file and folder under a root, by relative path: folders as such,
     * files with size, modification time and SHA-256.
     */
    private static Map<String, String> snapshot(Path root) throws IOException {
        Map<String, String> entries = new TreeMap<>();
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : (Iterable<Path>) paths::iterator) {
                String name = root.relativize(path).toString().replace('\\', '/');
                BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
                entries.put(name, attributes.isDirectory() ? "dir"
                        : attributes.size() + " " + attributes.lastModifiedTime().toMillis() + " " + sha256(path));
            }
        }
        return entries;
    }

    private static String sha256(Path file) throws IOException {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /**
     * The raw {@code file:} URL Equinox keeps for a folder (built with
     * {@code File.toURL()}: not encoded, with a trailing slash).
     */
    private static String equinoxUrl(Path folder) {
        String path = folder.toAbsolutePath().toString().replace('\\', '/');
        return "file:" + (path.startsWith("/") ? "" : "/") + path + (path.endsWith("/") ? "" : "/");
    }

    private static void assertSameFolder(Path expected, Path actual) throws IOException {
        assertTrue("expected the folder " + expected + ", got " + actual, Files.isSameFile(expected, actual));
    }

    private static void restoreProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    /**
     * An instance Location of the test, set or not, with or without a
     * default. Like Equinox's {@code BasicLocation}, {@code getURL()} on a
     * location that is not set fixes it on its default; the calls that do so
     * are counted.
     */
    private static final class TestLocation implements Location {

        private URL value;
        private final URL defaultValue;
        private int urlReadsWhileUnset;

        TestLocation(URL value, URL defaultValue) {
            this.value = value;
            this.defaultValue = defaultValue;
        }

        synchronized int urlReadsWhileUnset() {
            return urlReadsWhileUnset;
        }

        @Override
        public boolean allowsDefault() {
            return defaultValue != null;
        }

        @Override
        public URL getDefault() {
            return defaultValue;
        }

        @Override
        public Location getParentLocation() {
            return null;
        }

        @Override
        public synchronized URL getURL() {
            if (value == null) {
                urlReadsWhileUnset++;
                value = defaultValue;
            }
            return value;
        }

        @Override
        public synchronized boolean isSet() {
            return value != null;
        }

        @Override
        public boolean isReadOnly() {
            return false;
        }

        @Override
        @Deprecated
        public boolean setURL(URL url, boolean lock) {
            return set(url, lock);
        }

        @Override
        public synchronized boolean set(URL url, boolean lock) {
            if (value != null) {
                throw new IllegalStateException("location already set");
            }
            value = url;
            return true;
        }

        @Override
        public boolean set(URL url, boolean lock, String lockFilePath) {
            return set(url, lock);
        }

        @Override
        public boolean lock() {
            return false;
        }

        @Override
        public void release() {
            // nothing is locked
        }

        @Override
        public boolean isLocked() {
            return false;
        }

        @Override
        public Location createLocation(Location parent, URL defaultLocation, boolean readonly) {
            throw new UnsupportedOperationException("not used by the resolver");
        }

        @Override
        public URL getDataArea(String path) {
            throw new UnsupportedOperationException("not used by the resolver");
        }
    }

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}
