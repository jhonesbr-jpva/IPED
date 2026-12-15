package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.PrintStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.DirectoryStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.swing.JProgressBar;
import javax.swing.JTable;
import javax.swing.SortOrder;
import javax.swing.SwingWorker;
import javax.swing.table.DefaultTableModel;

import org.apache.lucene.document.Document;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.store.FSDirectory;
import org.apache.lucene.util.Bits;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import iped.data.IIPEDSource;
import iped.data.IItemId;
import iped.data.IMultiBookmarks;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.QueryBuilder;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.api.ItemId;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.geo.GeoIndex;
import iped.rcp.core.geo.GeoIndex.GeoItem;
import iped.rcp.core.geo.GeoLeadInfo;
import iped.rcp.core.geo.GeoMarkerBatches;
import iped.rcp.core.geo.GeoSelectionRules;
import iped.rcp.core.geo.KmlExporter;
import iped.rcp.core.geo.MapTileSettings;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.SourceSnapshot;
import iped.rcp.tests.parity.CaseCreationEquivalenceTest.IpedRootFileGuard;
import iped.rcp.tests.parity.CaseCreationEquivalenceTest.PycacheGuard;
import iped.search.IIPEDSearcher;
import iped.search.IMultiSearchResult;
import iped.utils.UTF8Properties;
import iped.viewers.api.IMultiSearchResultProvider;

/**
 * Finding G11 (US3-AS1) of the map, task T137 (1/2) (inventory MP-05, MP-07,
 * MP-10, MP-11, MP-12 and MP-13; defects D-1, D-3, D-8 and D-9 of research
 * R15.7 corrected): the set {@code (item, lat, lon)} the map plots, one entry
 * per location, is the one a computation with plain Lucene over the index of
 * the case gives — the geo-referenced items of the active result, with the
 * filters of the UI, from the first display on (D-3), in the order of the
 * table — and it stays so after a sort and after a near-live reload, with the
 * same marker ids, which the display only references once the creation made
 * them (D-1). The count of the markers shown is that of the entries (the
 * {@code #resultsinfo} of the page, MP-05).
 *
 * <h2>Legs</h2>
 * <ol>
 * <li>The case copy ({@code -Dcase.dir}), in this JVM: the geo index of the
 * session is the set of the items with a stored location that Lucene reads
 * from the index, and the plotted set of the listing of the case and of a
 * listing narrowed by a filter of the evidence tree is the Lucene one. The
 * copy of the reference case has no geo-referenced item (0 on 2026-12-15), so
 * this leg proves the empty case only.</li>
 * <li>A case processed by the release ({@code -Diped.install.dir}) from a KML
 * and a GPX written by the test (placemarks with accents and a hostile name,
 * a line, a folder, waypoints and a track of four points), in a child JVM
 * ({@link ChildJvm}: the engine configuration of a JVM is the one of its
 * first case): the same comparisons with a real narrowing and a sort; a
 * near-live reload ({@code reloadSources}) that keeps every item of the index;
 * the lead item of the track, its trail through the first marker of each point
 * sorted by name and no feature (the command still takes the previous one
 * off, D-9), the feature of the track folder (the array the engine writes with
 * a comma after each feature) and of the line as strict JSON; the KML of the
 * RCP equal to the one of the legacy {@code GetResultsKMLWorker} over the same
 * rows, columns, selection and marking, written in UTF-8 (D-8); and the tile
 * sources of the {@code GEOConfig.txt} of the case.</li>
 * </ol>
 * The processing runs with a home folder in the work folder, so the
 * {@code ~/.iped} of the user is not written ({@link IpedRootFileGuard} and
 * {@link PycacheGuard} as backstops, as in {@link ExternalSimilarityParityTest});
 * the work folder is deleted at the end ({@code -Diped.test.keep=true} keeps
 * it). Test code is outside FR-031 (research R17): the legacy worker needs a
 * {@code JTable}, which needs no display.
 */
class GeoPlottedSetParityTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(GeoPlottedSetParityTest.class);

    static final String RESULT_LINE = "T137-RESULT ";

    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(10);

    /** An entry of a display command: {@code ["<id>",<tour>,}. */
    private static final Pattern ENTRY = Pattern.compile("\\[\"([0-9_]+)\",(\\d+),");

    @Test
    void thePlottedSetOfTheCaseCopyIsTheOneLuceneReads() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the G11 leg of the copy");
        Path copy = Path.of(caseDir.trim());
        CaseBookmarkFiles files = CaseBookmarkFiles.snapshot(List.of(copy));
        try {
            List<String> results = new Legs(copy, false, System.out).run();
            results.forEach(line -> LOGGER.info("T137 G11 copy: {}", line));
        } finally {
            files.restore();
        }
    }

    @Test
    void thePlottedSetOfAProcessedGeoCaseIsTheOneLuceneReadsAndItsKmlTheLegacyOne() throws Exception {
        Path installRoot = ExternalSimilarityParityTest.installRootOrSkip();
        Path work = Files.createTempDirectory("iped-rcp-t137-").toRealPath();
        try (PycacheGuard pycache = PycacheGuard.snapshot(installRoot);
                IpedRootFileGuard ipedRoot = IpedRootFileGuard.snapshot(installRoot)) {
            Path evidence = Files.createDirectories(work.resolve("evidence"));
            Files.writeString(evidence.resolve("places.kml"), PLACES_KML, StandardCharsets.UTF_8);
            Files.writeString(evidence.resolve("walk.gpx"), WALK_GPX, StandardCharsets.UTF_8);
            Path caseDir = work.resolve("case");
            ProcessingRun run = ExternalSimilarityParityTest.process(installRoot, evidence, caseDir, work);
            if (!run.succeeded()) {
                fail(run.failureReport());
            }
            LOGGER.info("T137 G11: the release processed the KML and the GPX in {} s", run.elapsed.toMillis() / 1000.0);
            List<String> lines = ChildJvm.run(Child.class, CHILD_TIMEOUT,
                    Map.of(ExternalSimilarityParityTest.NO_BYTECODE_ENV, "1"), caseDir.toString(),
                    Files.createDirectories(work.resolve("kml")).toString(), legacyGeoJar(installRoot).toString());
            List<String> results = new ArrayList<>();
            for (String line : lines) {
                if (line.startsWith(RESULT_LINE)) {
                    results.add(line.substring(RESULT_LINE.length()));
                }
            }
            assertTrue(results.size() >= 6, () -> "the child JVM printed too few results:\n" + String.join("\n", lines));
            // evidence in the surefire report (the test output is kept there)
            results.forEach(line -> System.out.println("T137 G11 processed case: " + line));
        } finally {
            ExternalSimilarityParityTest.cleanUp(work);
        }
    }

    /**
     * The jar of {@code iped-geo} of the release: the legacy KML worker, which
     * the child loads apart (the module is not on the class path of this
     * harness: with it and without its geotools, the Tika of a case open would
     * fail on its {@code GeofileParser}).
     */
    private static Path legacyGeoJar(Path installRoot) throws IOException {
        try (DirectoryStream<Path> jars = Files.newDirectoryStream(installRoot.resolve("lib"), "iped-geo-*.jar")) {
            for (Path jar : jars) {
                return jar;
            }
        }
        throw new AssertionError("no iped-geo jar in " + installRoot.resolve("lib"));
    }

    /** Entry point of the child JVM: {@code <case> <folder of the KML file> <iped-geo jar>}. */
    static final class Child {

        private Child() {
        }

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            int status = 0;
            try {
                Legs legs = new Legs(Path.of(args[0]), true, out);
                legs.kmlFolder = Path.of(args[1]);
                legs.legacyGeoJar = Path.of(args[2]);
                for (String result : legs.run()) {
                    out.println(RESULT_LINE + result);
                }
            } catch (Throwable e) {
                e.printStackTrace(out);
                status = 1;
            }
            out.flush();
            System.exit(status);
        }
    }

    /** A document of the index as plain Lucene reads it. */
    record Doc(int id, String parentId, String name, List<float[]> locations) {
    }

    /** The legs over one case: the session of the RCP against plain Lucene. */
    static final class Legs {

        private final Path caseDir;
        private final boolean processed;
        private final PrintStream out;
        private Path kmlFolder;
        private Path legacyGeoJar;
        private final List<String> results = new ArrayList<>();

        /** Every document with an id (processed case) or those with a location (the copy). */
        private Map<Integer, Doc> docs;
        /** The parent of the first document that has one (the filter of the copy). */
        private String anyParent;

        Legs(Path caseDir, boolean processed, PrintStream out) {
            this.caseDir = caseDir;
            this.processed = processed;
            this.out = out;
        }

        List<String> run() throws Exception {
            readIndex();
            CaseSessionService sessions = new CaseSessionService();
            // in the order of the DS runtime: the filters before the search service
            FilterStateService filters = new FilterStateService(sessions);
            SearchService search = new SearchService(sessions, filters);
            CaseSession session = sessions.open(List.of(caseDir));
            try {
                if (processed) {
                    // the texts of the KML in one language: the legacy catalog of the map takes the
                    // locale of the case, which the open set (LocaleConfig); the RCP one is read again
                    // with it, and both from the same folder (the UI locale against the case locale
                    // is the pending proposal T215)
                    Messages.reset();
                    Messages.getLocale();
                    Messages.exportEngineLocalizationDir();
                }
                IPEDMultiSource source = session.getSource();
                Map<Integer, Doc> geo = geoDocs();

                // 1. the first display, the listing of the whole case
                ResultSet all = search.runSearch("");
                GeoIndex index = GeoIndex.build(SourceSnapshot.current(sessions), null, () -> false);
                assertEquals(new TreeMap<>(geo).keySet(), ids(index.items()),
                        "the geo index is the set of the items with a stored location");
                assertEquals(locations(geo.values()), index.markerCount(), "one marker per location");
                List<String> created = createdIds(index, source);
                checkPlotted("the listing of the case", all, index, geo, created, source);

                // 2. a filter of the UI set before the first display of its listing (D-3)
                String parent = processed ? docByName("S\u00e3o Paulo").parentId() : anyParent;
                assertNotNull(parent, "a parent to filter by");
                filters.setQueryFilter(FilterStateService.EVIDENCE_TREE,
                        new QueryBuilder(source).getQuery(BasicProps.PARENTID + ":" + parent), "T137 G11");
                ResultSet filtered = search.runSearch("");
                Map<Integer, Doc> expected = new LinkedHashMap<>();
                geo.forEach((id, doc) -> {
                    if (parent.equals(doc.parentId())) {
                        expected.put(id, doc);
                    }
                });
                List<GeoItem> plotted = checkPlotted("a listing filtered by the parent " + parent, filtered, index,
                        expected, created, source);
                if (processed) {
                    assertTrue(plotted.size() > 0 && plotted.size() < geo.size(),
                            "the filter narrows the plotted set: " + plotted.size() + " of " + geo.size());
                }
                if (!processed) {
                    return results;
                }

                // 3. a sort of the listing: the same set in the new order of the table, the same ids (D-1)
                ResultSet sorted = search.sortBy(BasicProps.NAME, false);
                assertNotNull(sorted, "the sort installs its result set");
                checkPlotted("the filtered listing sorted by name, descending", sorted, index, expected, created,
                        source);
                assertEquals("name-DESC", GeoMarkerBatches.tourOrderLabel(sorted.sortField(), sorted.sortAscending()));

                // 4. a near-live reload: the index read again keeps every item, nothing to create
                assertTrue(sessions.reloadSources(), "the reload of a readable case");
                assertFalse(index.isCurrent(sessions), "the replaced source");
                GeoIndex reloaded = GeoIndex.build(SourceSnapshot.current(sessions), index, () -> false);
                for (GeoItem item : index.items()) {
                    assertSame(item, reloaded.get(item.sourceId(), item.id()), "an item is not read again");
                }
                assertEquals(List.of(), reloaded.itemsNotIn(index), "no marker to create after the reload");
                assertTrue(reloaded.isCurrent(sessions));
                IPEDMultiSource current = sessions.getSession().getSource();
                checkPlotted("the refresh of the reload", search.getCurrent(), reloaded, expected, created, current);

                // 5. the lead item: the trail of a track, the features (D-1, D-9, D-7)
                checkLeads(current, reloaded);

                // 6. the KML of the RCP is the legacy one, in UTF-8 (D-8)
                checkKml(current, reloaded, search.getCurrent());

                // 7. the tile sources of the GEOConfig.txt of the case
                checkTileSources();
                return results;
            } finally {
                sessions.close();
            }
        }

        /**
         * The plotted set of {@code listing}: the Lucene locations of its geo
         * items, in the order of its rows, displayed with the ids the creation
         * made, a tour from 0 and the count of its entries.
         */
        private List<GeoItem> checkPlotted(String what, ResultSet listing, GeoIndex index, Map<Integer, Doc> expected,
                List<String> created, IPEDMultiSource source) {
            List<GeoItem> plotted = GeoSelectionRules.plotted(listing.result(), index, () -> false);
            // the order of the rows of the listing, with the membership read by Lucene
            List<Integer> order = new ArrayList<>();
            Set<Integer> seen = new HashSet<>();
            MultiSearchResult rows = listing.result();
            for (int row = 0; row < rows.getLength(); row++) {
                int id = rows.getItem(row).getId();
                if (expected.containsKey(id) && seen.add(id)) {
                    order.add(id);
                }
            }
            assertEquals(order, new ArrayList<>(ids(plotted)), what + ": the geo items of the rows, in their order");
            assertEquals(triples(expected.values()), triples(plotted), what + ": one entry per location");

            IMultiBookmarks marks = source.getMultiBookmarks();
            List<String> commands = GeoMarkerBatches.showCommands(plotted,
                    item -> marks.isChecked(new iped.engine.data.ItemId(item.sourceId(), item.id())),
                    GeoMarkerBatches.tourOrderLabel(listing.sortField(), listing.sortAscending()));
            List<String> shown = new ArrayList<>();
            List<Integer> tour = new ArrayList<>();
            for (String command : commands) {
                Matcher entry = ENTRY.matcher(command);
                while (command.startsWith("track.showMarkers(") && entry.find()) {
                    shown.add(entry.group(1));
                    tour.add(Integer.parseInt(entry.group(2)));
                }
            }
            assertTrue(new HashSet<>(created).containsAll(shown), what + ": the display names only created markers");
            for (int i = 0; i < tour.size(); i++) {
                assertEquals(i, tour.get(i), what + ": the tour goes on without a gap");
            }
            int count = locations(expected.values());
            assertEquals(count, shown.size(), what + ": the count of the page (#resultsinfo) is that of the entries");
            assertTrue(commands.get(commands.size() - 2).endsWith(count > 0 ? "track.orderVisibleMarkers();"
                    : "doFullyLoaded();"), commands.get(commands.size() - 2));
            results.add(String.format(Locale.ROOT, "%s: %d rows, %d geo items, %d markers equal to Lucene", what,
                    rows.getLength(), plotted.size(), shown.size()));
            return plotted;
        }

        /** The markers the creation commands of the whole index make. */
        private List<String> createdIds(GeoIndex index, IPEDMultiSource source) {
            IMultiBookmarks marks = source.getMultiBookmarks();
            List<String> created = new ArrayList<>();
            for (String command : GeoMarkerBatches.createCommands(index.items(),
                    item -> marks.isChecked(new iped.engine.data.ItemId(item.sourceId(), item.id())),
                    GeoMarkerBatches.markerDescription())) {
                assertTrue(command.startsWith("track.createMarkers(["), command);
                assertFalse(command.contains("<") || command.contains(">") || command.contains("'"),
                        "every name goes HTML-encoded in a JSON string (D-7): " + command);
                Matcher entry = ENTRY.matcher(command);
                while (entry.find()) {
                    created.add(entry.group(1));
                }
            }
            assertEquals(index.markerCount(), created.size());
            assertEquals(created.size(), new HashSet<>(created).size(), "every marker has an id of its own");
            return created;
        }

        private void checkLeads(IPEDMultiSource source, GeoIndex index) throws IOException {
            // a point of the track: the trail goes through every point, by name
            Doc point = docByName("placemark2");
            GeoLeadInfo lead = GeoLeadInfo.of(source, index, new ItemId(0, point.id()));
            List<Doc> siblings = new ArrayList<>();
            for (Doc doc : docs.values()) {
                if (point.parentId().equals(doc.parentId())) {
                    siblings.add(doc);
                }
            }
            siblings.sort(Comparator.comparing(Doc::name));
            List<String> trail = new ArrayList<>();
            for (Doc doc : siblings) {
                trail.add("0_" + doc.id());
            }
            assertEquals(4, trail.size(), "the four points of the track");
            assertEquals(trail, lead.trailIds(), "the trail of the track, by name");
            assertEquals(GeoMarkerBatches.PAGE_ID_PREFIX + "0_" + point.id(), lead.leadPageId());
            assertNull(lead.featureJson(), "a point has no feature");
            String command = lead.command();
            assertTrue(command.contains("track.drawPolyline(") && command.contains("track.hideLastFeature();")
                    && !command.contains("drawFeature"), "a lead without a feature takes the previous one off: " + command);

            // the track folder: no marker, its features as a JSON array
            GeoLeadInfo folder = GeoLeadInfo.of(source, index, new ItemId(0, docByName("Morning walk").id()));
            assertNull(folder.leadPageId());
            assertEquals(List.of(), folder.trailIds(), "the parent of the folder is no track");
            JsonElement features = JsonParser.parseString(folder.featureJson());
            assertTrue(features.isJsonArray() && features.getAsJsonArray().size() == 4,
                    "the four features of the folder: " + folder.featureJson());

            // the line: its feature as a JSON object, and its centroid as its marker
            Doc line = docByName("Rota <img src=x onerror=alert(1)>");
            GeoLeadInfo route = GeoLeadInfo.of(source, index, new ItemId(0, line.id()));
            assertEquals(GeoMarkerBatches.PAGE_ID_PREFIX + "0_" + line.id(), route.leadPageId());
            assertEquals("Feature", JsonParser.parseString(route.featureJson()).getAsJsonObject().get("type")
                    .getAsString());
            assertTrue(route.command().contains("track.drawFeature(JSON.parse(\""), route.command());
            results.add("leads: the trail of a track point through its " + trail.size()
                    + " points by name, the features of the track folder (" + features.getAsJsonArray().size()
                    + ") and of the line as strict JSON, every change taking the previous feature off");
        }

        private void checkKml(IPEDMultiSource source, GeoIndex index, ResultSet listing) throws Exception {
            // the filtered listing sorted by name, two rows selected, a geo item checked in memory
            ResultSet rows = listing;
            List<String> columns = KmlExporter
                    .exportedColumns(List.of("$score", "$bookmark", "name", "category", "id", "created", "$checked"));
            assertEquals(List.of("name", "category", "id", "created"), columns);
            Set<Integer> selected = Set.of(0, 2);
            IMultiBookmarks marks = source.getMultiBookmarks();
            IItemId checked = new iped.engine.data.ItemId(0, docByName("Bras\u00edlia").id());
            marks.setChecked(true, checked);

            String rcp = KmlExporter.kml(source, index, rows.result(), columns, rows.sortField(), rows.sortAscending(),
                    selected::contains, marks::isChecked, () -> false);

            JTable table = new JTable(new DefaultTableModel(rows.size(), 1));
            for (int row : selected) {
                table.addRowSelectionInterval(row, row);
            }
            LegacyProvider provider = new LegacyProvider(source, rows.result(), table, rows.sortField(),
                    rows.sortAscending());
            String legacy;
            // the legacy worker, loaded apart from the release jar of iped-geo (its other classes from here)
            try (URLClassLoader geo = new URLClassLoader(new URL[] { legacyGeoJar.toUri().toURL() },
                    Legs.class.getClassLoader())) {
                Class<?> type = geo.loadClass("iped.geo.kml.GetResultsKMLWorker");
                SwingWorker<?, ?> worker = (SwingWorker<?, ?>) type
                        .getConstructor(IMultiSearchResultProvider.class, String[].class, JProgressBar.class,
                                Consumer.class)
                        .newInstance(provider, columns.toArray(new String[0]), null, null);
                worker.execute();
                Object result = worker.get();
                legacy = (String) result.getClass().getMethod("getKML").invoke(result);
            }
            assertTrue(legacy.contains("<Placemark>"), "the legacy KML lists the placemarks: " + legacy);
            assertEquals(legacy, rcp, "the KML of the RCP is the legacy document");

            Path file = kmlFolder.resolve("results.kml");
            KmlExporter.write(file, rcp);
            byte[] bytes = Files.readAllBytes(file);
            assertArrayEquals(rcp.getBytes(StandardCharsets.UTF_8), bytes, "written in UTF-8 (D-8)");
            assertTrue(new String(bytes, StandardCharsets.ISO_8859_1).contains("S\u00c3\u00a3o Paulo"),
                    "the a with tilde as the UTF-8 bytes C3 A3");
            int placemarks = rcp.split("<Placemark>", -1).length - 1;
            results.add("KML: " + placemarks + " placemarks of " + rows.size()
                    + " filtered rows sorted by name, two selected and one checked, equal to the legacy"
                    + " GetResultsKMLWorker, "
                    + bytes.length + " bytes in UTF-8");
        }

        private void checkTileSources() throws IOException {
            // read as the legacy reads it (UTF8Properties: the key ends at the first '=')
            UTF8Properties config = new UTF8Properties();
            config.load(caseDir.resolve("iped").resolve("conf").resolve("GEOConfig.txt").toFile());
            MapTileSettings.GeoConfig sources = MapTileSettings.geoConfig();
            assertEquals(config.getProperty("tileServerUrlPattern"), sources.defaultUrl());
            Set<String> names = new HashSet<>(config.stringPropertyNames());
            names.remove("tileServerUrlPattern");
            assertEquals(names, sources.sources().keySet());
            for (String name : names) {
                assertEquals(config.getProperty(name), sources.sources().get(name), name);
            }
            results.add("tile sources: the default and " + names.size() + " named sources of the GEOConfig.txt of the case");
        }

        // ------------------------------------------------------------------
        // plain Lucene

        private void readIndex() throws IOException {
            docs = new TreeMap<>();
            Set<String> fields = Set.of(BasicProps.ID, BasicProps.PARENTID, BasicProps.NAME, ExtraProperties.LOCATIONS);
            try (FSDirectory directory = FSDirectory.open(caseDir.resolve("iped").resolve("index"));
                    DirectoryReader reader = DirectoryReader.open(directory)) {
                for (LeafReaderContext context : reader.leaves()) {
                    LeafReader leaf = context.reader();
                    Bits live = leaf.getLiveDocs();
                    for (int doc = 0; doc < leaf.maxDoc(); doc++) {
                        if (live != null && !live.get(doc)) {
                            continue;
                        }
                        Document document = leaf.document(doc, fields);
                        String id = document.get(BasicProps.ID);
                        if (id == null) {
                            continue;
                        }
                        String parentId = document.get(BasicProps.PARENTID);
                        if (anyParent == null && parentId != null && !parentId.isBlank()) {
                            anyParent = parentId.trim();
                        }
                        List<float[]> locations = new ArrayList<>();
                        for (String value : document.getValues(ExtraProperties.LOCATIONS)) {
                            String[] parts = value.split(";");
                            locations.add(new float[] { Float.parseFloat(parts[0].trim()),
                                    Float.parseFloat(parts[1].trim()) });
                        }
                        if (processed || !locations.isEmpty()) {
                            docs.put(Integer.parseInt(id.trim()), new Doc(Integer.parseInt(id.trim()),
                                    parentId == null ? null : parentId.trim(), document.get(BasicProps.NAME),
                                    locations));
                        }
                    }
                }
            }
        }

        private Map<Integer, Doc> geoDocs() {
            Map<Integer, Doc> geo = new LinkedHashMap<>();
            docs.forEach((id, doc) -> {
                if (!doc.locations().isEmpty()) {
                    geo.put(id, doc);
                }
            });
            return geo;
        }

        private Doc docByName(String name) {
            for (Doc doc : docs.values()) {
                if (name.equals(doc.name())) {
                    return doc;
                }
            }
            throw new AssertionError("no item named " + name + " in " + caseDir);
        }

        private static int locations(Iterable<Doc> docs) {
            int count = 0;
            for (Doc doc : docs) {
                count += doc.locations().size();
            }
            return count;
        }

        private static List<String> triples(Iterable<Doc> docs) {
            List<String> triples = new ArrayList<>();
            for (Doc doc : docs) {
                for (float[] location : doc.locations()) {
                    triples.add("0_" + doc.id() + " " + location[0] + " " + location[1]);
                }
            }
            Collections.sort(triples);
            return triples;
        }

        private static List<String> triples(List<GeoItem> plotted) {
            List<String> triples = new ArrayList<>();
            for (GeoMarkerBatches.Marker marker : GeoMarkerBatches.markers(plotted)) {
                triples.add(marker.item().sourceId() + "_" + marker.item().id() + " " + marker.position().latitude()
                        + " " + marker.position().longitude());
            }
            Collections.sort(triples);
            return triples;
        }

        private static Set<Integer> ids(Iterable<GeoItem> items) {
            Set<Integer> ids = new java.util.LinkedHashSet<>();
            for (GeoItem item : items) {
                assertEquals(0, item.sourceId(), "a case of its own");
                ids.add(item.id());
            }
            return ids;
        }
    }

    /**
     * What the legacy {@code GetResultsKMLWorker} reads of the legacy
     * {@code App}: the rows, the table with its selection, the sort and the
     * source.
     */
    private static final class LegacyProvider implements IMultiSearchResultProvider {

        private final IPEDMultiSource source;
        private final MultiSearchResult rows;
        private final JTable table;
        private final String sortField;
        private final boolean ascending;

        LegacyProvider(IPEDMultiSource source, MultiSearchResult rows, JTable table, String sortField,
                boolean ascending) {
            this.source = source;
            this.rows = rows;
            this.table = table;
            this.sortField = sortField;
            this.ascending = ascending;
        }

        @Override
        public IMultiSearchResult getResults() {
            return rows;
        }

        @Override
        public JTable getResultsTable() {
            return table;
        }

        @Override
        public String getSortColumn() {
            if (sortField == null) {
                // the legacy table without a sort key fails here, and the worker takes the id
                throw new IndexOutOfBoundsException("no sort key");
            }
            return sortField;
        }

        @Override
        public SortOrder getSortOrder() {
            return ascending ? SortOrder.ASCENDING : SortOrder.DESCENDING;
        }

        @Override
        public IIPEDSource getIPEDSource() {
            return source;
        }

        @Override
        public IIPEDSearcher createNewSearch(String query) {
            return new IPEDSearcher(source, query);
        }

        @Override
        public IIPEDSearcher createNewSearch(String query, boolean applyFilters) {
            return new IPEDSearcher(source, query);
        }

        @Override
        public IIPEDSearcher createNewSearch(String query, String[] sortFields) {
            return new IPEDSearcher(source, query, sortFields);
        }
    }

    /** Placemarks with accents and a hostile name, a line, and a folder of two. */
    static final String PLACES_KML = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
            + "<kml xmlns=\"http://www.opengis.net/kml/2.2\">\n<Document>\n<name>T137 places</name>\n"
            + "<Placemark><name>S\u00e3o Paulo</name><description>Capital paulista</description>"
            + "<Point><coordinates>-46.633308,-23.55052,760</coordinates></Point></Placemark>\n"
            + "<Placemark><name>Bras\u00edlia</name><description>Capital federal</description>"
            + "<Point><coordinates>-47.882166,-15.794229,1172</coordinates></Point></Placemark>\n"
            + "<Placemark><name>Rio de Janeiro</name><description>Cidade maravilhosa</description>"
            + "<Point><coordinates>-43.172897,-22.906847,0</coordinates></Point></Placemark>\n"
            + "<Placemark><name>Rota &lt;img src=x onerror=alert(1)&gt;</name><description>Linha</description>"
            + "<LineString><coordinates>-46.6,-23.5,0 -47.0,-23.0,0 -47.5,-22.5,0</coordinates></LineString>"
            + "</Placemark>\n<Folder><name>Sul</name>\n"
            + "<Placemark><name>Curitiba</name><description>Capital do Paran\u00e1</description>"
            + "<Point><coordinates>-49.2733,-25.4284,934</coordinates></Point></Placemark>\n"
            + "<Placemark><name>Florian\u00f3polis</name><description>Ilha</description>"
            + "<Point><coordinates>-48.548,-27.5954,3</coordinates></Point></Placemark>\n"
            + "</Folder>\n</Document>\n</kml>\n";

    /** Two waypoints and a track of four points. */
    static final String WALK_GPX = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
            + "<gpx version=\"1.1\" creator=\"T137\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n"
            + "<wpt lat=\"-23.0\" lon=\"-45.0\"><name>Waypoint A</name></wpt>\n"
            + "<wpt lat=\"-22.5\" lon=\"-44.5\"><name>Waypoint B</name></wpt>\n"
            + "<trk><name>Morning walk</name><trkseg>\n"
            + "<trkpt lat=\"-23.561\" lon=\"-46.641\"><ele>760</ele><time>2026-01-01T10:00:00Z</time></trkpt>\n"
            + "<trkpt lat=\"-23.572\" lon=\"-46.652\"><ele>761</ele><time>2026-01-01T10:05:00Z</time></trkpt>\n"
            + "<trkpt lat=\"-23.583\" lon=\"-46.663\"><ele>762</ele><time>2026-01-01T10:10:00Z</time></trkpt>\n"
            + "<trkpt lat=\"-23.594\" lon=\"-46.674\"><ele>763</ele><time>2026-01-01T10:15:00Z</time></trkpt>\n"
            + "</trkseg></trk>\n</gpx>\n";
}
