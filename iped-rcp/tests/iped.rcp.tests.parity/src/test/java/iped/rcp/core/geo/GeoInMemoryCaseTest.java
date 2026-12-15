package iped.rcp.core.geo;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field.Store;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.MultiSearchResult;
import iped.geo.parsers.GeofileParser;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.api.ItemId;
import iped.rcp.core.geo.GeoIndex.GeoItem;
import iped.rcp.core.geo.GeoIndex.Location;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.FakeSessionManager;
import iped.rcp.core.session.InMemoryCase;
import iped.rcp.core.session.SessionClosedException;
import iped.rcp.core.session.SourceSnapshot;

/**
 * T137 (1/2) over an in-memory case (the case copy has no item of several
 * locations, and no real case at hand has one: the chats store their
 * locations in their messages): the geo index read from the documents of a
 * source, with one marker per location of an item of three (defect D-1
 * corrected, divergence DV-92) before and after a near-live reload, which
 * reads only the items the replaced index did not have; the plotted markers of
 * a result, which are the stored locations of its rows read with plain Lucene
 * (the computation of finding G11 with an item of several locations); the KML
 * of the rows, the legacy document text for text, written in UTF-8 (defect
 * D-8 corrected, DV-97); and what the map shows for a lead item read from its
 * document (the first marker, the feature of a track folder as strict JSON).
 */
class GeoInMemoryCaseTest {

    private static final Path CASE = Path.of("in-memory-geo-case");

    private ByteBuffersDirectory directory;
    private DirectoryReader reader;
    private IPEDMultiSource source;
    private FakeSessionManager sessions;

    @TempDir
    Path folder;

    @BeforeEach
    void openTheCase() throws IOException {
        directory = new ByteBuffersDirectory();
        try (IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig())) {
            // 0: one location, an altitude and a creation date
            writer.addDocument(doc(0, "São Paulo", "Places", "2020-01-02T03:04:05Z", "760", null, null, null,
                    "-23.55052;-46.633308"));
            // 1: three locations (a chat that keeps the locations of its messages)
            writer.addDocument(doc(1, "Chat <b>&</b>", "Chats", "", null, null, null, null, "1.5;2.5", "3.5;4.5",
                    "5.5;6.5"));
            // 2: no location
            writer.addDocument(doc(2, "no location", "Places", null, null, null, null, null));
            // 3: a line: its centroid and its feature, in a folder that is no track
            writer.addDocument(doc(3, "Rota", "Routes", null, null, "{\"type\":\"Feature\",\"id\":\"line\"}", "2",
                    null, "-22.98;-47.03"));
            // 4: a track folder: no location, the features of its points with a comma after each
            writer.addDocument(doc(4, "Morning walk", "Places", null, null,
                    "[{\"type\":\"Feature\",\"id\":\"a\"},{\"type\":\"Feature\",\"id\":\"b\"},]", null, "1"));
            // 5: a location that does not parse
            writer.addDocument(doc(5, "bad", "Places", null, null, null, null, null, "x;y"));
            // 6: an item a near-live reload adds
            writer.addDocument(doc(6, "late", "Places", null, null, null, null, null, "7.25;8.75"));
        }
        reader = DirectoryReader.open(directory);
        source = InMemoryCase.of(reader);
        sessions = new FakeSessionManager();
        sessions.openSession(CASE, source);
    }

    @AfterEach
    void closeTheCase() throws IOException {
        sessions.close();
        reader.close();
        directory.close();
    }

    @Test
    void anItemOfThreeLocationsIsThreeMarkersAndAReloadReadsOnlyTheNewItems() throws IOException {
        SourceSnapshot first = SourceSnapshot.current(sessions);
        GeoIndex index = GeoIndex.build(first, candidates(0, 1, 2, 3, 4, 5), null, () -> false);
        assertEquals(List.of(new ItemId(0, 0), new ItemId(0, 1), new ItemId(0, 3)), itemIds(index.items()),
                "the items with a location that parses, in the order of the query");
        assertEquals(5, index.markerCount());
        GeoItem chat = index.get(0, 1);
        assertEquals(List.of(new Location(1.5f, 2.5f), new Location(3.5f, 4.5f), new Location(5.5f, 6.5f)),
                chat.locations());
        assertEquals(List.of("0_1_0", "0_1_1", "0_1_2"), chat.markerIds());
        assertEquals("Chat <b>&</b>", chat.name());
        assertTrue(index.isCurrent(sessions));

        // a near-live reload: the same items, taken as they were
        sessions.reload(InMemoryCase.of(reader));
        assertTrue(!index.isCurrent(sessions), "the replaced source");
        SourceSnapshot second = SourceSnapshot.current(sessions);
        GeoIndex reloaded = GeoIndex.build(second, candidates(0, 1, 2, 3, 4, 5), index, () -> false);
        assertSame(chat, reloaded.get(0, 1), "an item of the replaced index is not read again");
        assertEquals(List.of(), reloaded.itemsNotIn(index), "no marker to create");
        assertTrue(reloaded.isCurrent(sessions));

        // a reload that adds an item: only its markers are created
        GeoIndex grown = GeoIndex.build(second, candidates(0, 1, 2, 3, 4, 5, 6), reloaded, () -> false);
        assertEquals(List.of(new ItemId(0, 6)), itemIds(grown.itemsNotIn(reloaded)));
        assertEquals(List.of("0_6"), grown.get(0, 6).markerIds());

        // another session starts over
        sessions.close();
        sessions.openSession(CASE, InMemoryCase.of(reader));
        GeoIndex other = GeoIndex.build(SourceSnapshot.current(sessions), candidates(0, 1, 3), grown, () -> false);
        assertNotSame(chat, other.get(0, 1), "an index of another session is not reused");
        assertEquals(3, other.itemsNotIn(grown).size(), "a switch of case creates every marker again");
        assertTrue(!grown.isCurrent(sessions));

        assertThrows(CancellationException.class, () -> GeoIndex.build(SourceSnapshot.current(sessions),
                candidates(new int[300]), null, () -> true));
    }

    @Test
    void theIndexOfAClosedSourceEndsAsACancellation() throws IOException {
        SourceSnapshot snapshot = SourceSnapshot.current(sessions);
        reader.close();
        assertThrows(SessionClosedException.class, () -> GeoIndex.build(snapshot, candidates(0, 1), null, null));
    }

    @Test
    void thePlottedMarkersAreTheStoredLocationsOfTheRowsReadWithLucene() throws IOException {
        GeoIndex index = GeoIndex.build(SourceSnapshot.current(sessions), candidates(0, 1, 2, 3, 4, 5, 6), null,
                null);
        // the rows of the table: a filter left item 6 out, a sort put 3 first
        MultiSearchResult rows = rows(3, 2, 1, 5, 0);
        List<GeoItem> plotted = GeoSelectionRules.plotted(rows, index, null);
        List<String> rcp = new ArrayList<>();
        for (GeoMarkerBatches.Marker marker : GeoMarkerBatches.markers(plotted)) {
            rcp.add(marker.item().sourceId() + "_" + marker.item().id() + " " + marker.position().latitude() + " "
                    + marker.position().longitude() + " tour " + marker.tour());
        }
        // the same with plain Lucene: the stored values of the rows, one entry per location
        List<String> lucene = new ArrayList<>();
        int tour = 0;
        for (int row = 0; row < rows.getLength(); row++) {
            int doc = rows.getItem(row).getId();
            for (String value : reader.document(doc).getValues(ExtraProperties.LOCATIONS)) {
                String[] parts = value.split(";");
                try {
                    lucene.add("0_" + doc + " " + Float.parseFloat(parts[0].trim()) + " "
                            + Float.parseFloat(parts[1].trim()) + " tour " + tour);
                    tour++;
                } catch (NumberFormatException e) {
                    // the engine never indexes such a value: no marker
                }
            }
        }
        assertEquals(lucene, rcp, "one marker per location of each geo row, in the order of the table");
        assertEquals(5, rcp.size());
    }

    @Test
    void theKmlIsTheLegacyDocumentWrittenInUtf8() throws IOException {
        GeoIndex index = GeoIndex.build(SourceSnapshot.current(sessions), candidates(0, 1, 2, 3, 4, 5), null, null);
        List<String> columns = KmlExporter
                .exportedColumns(List.of("$score", "$bookmark", "name", "category", "id", "$checked"));
        assertEquals(List.of("name", "category", "id"), columns, "the visible columns without the pseudo-columns");
        String kml = KmlExporter.kml(source, index, rows(3, 2, 1, 0), columns, "name", false, row -> row == 0,
                item -> item.getId() == 1, null);

        StringBuilder tour = new StringBuilder();
        StringBuilder expected = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<kml xmlns=\"http://www.opengis.net/kml/2.2\" xmlns:gx=\"http://www.google.com/kml/ext/2.2\" >"
                + "<Document><name>" + text("KMLResult.SearchResults") + "</name><open>1</open><description>"
                + text("KMLResult.SearchResultsDescription") + "</description><Style id=\"basico\"><BalloonStyle>"
                + "<![CDATA[ $[name] <br/> $[description] <br/> " + text("KMLResult.ShowInTree")
                + "]]></BalloonStyle></Style><Folder><name>" + text("KMLResult.Results") + "</name>");
        // row 0: item 3, selected, without a creation date ("null", as the legacy writes it)
        expected.append(placemark("marker_0_3", "Rota", "name:Rota",
                "<Point><coordinates>-47.03,-22.98,0</coordinates></Point>",
                data("name", "Rota") + data("category", "Routes") + data("id", "marker_0_3")
                        + data("checked", "false") + data("selected", "true"),
                "null"));
        tour.append(stop("marker_0_3", "-47.03", "-22.98"));
        // row 1: item 2 has no location; row 2: item 1, three placemarks, checked, empty creation date
        String[][] chat = { { "2.5", "1.5" }, { "4.5", "3.5" }, { "6.5", "5.5" } };
        for (int n = 0; n < 3; n++) {
            String id = "marker_0_1_" + n;
            expected.append(placemark(id, "Chat &lt;b&gt;&amp;&lt;/b&gt;", "name:Chat &lt;b&gt;&amp;&lt;/b&gt;",
                    "<Point><coordinates>" + chat[n][0] + "," + chat[n][1] + ",0</coordinates></Point>",
                    data("name", "Chat &lt;b&gt;&amp;&lt;/b&gt;") + data("category", "Chats") + data("id", id)
                            + data("checked", "true") + data("selected", "false"),
                    ""));
            tour.append(stop(id, chat[n][0], chat[n][1]));
        }
        // row 3: item 0, with its altitude and its creation date in GMT
        expected.append(placemark("marker_0_0", "São Paulo", "name:São Paulo",
                "<Point><altitudemode>absolute</altitudemode><extrude>1</extrude>"
                        + "<coordinates>-46.633308,-23.55052,760</coordinates></Point>",
                data("name", "São Paulo") + data("category", "Places") + data("id", "marker_0_0")
                        + data("checked", "false") + data("selected", "false"),
                "2020-01-02T03:04:05Z"));
        tour.append(stop("marker_0_0", "-46.633308", "-23.55052"));
        expected.append("</Folder><gx:Tour>  <name>name-DESC</name>  <gx:Playlist>").append(tour)
                .append("  </gx:Playlist></gx:Tour></Document></kml>");
        assertEquals(expected.toString(), kml);

        // the order of the id: the description names the placemark
        String byId = KmlExporter.kml(source, index, rows(0), List.of(), null, true, row -> false, item -> false,
                null);
        assertTrue(byId.contains("<description>id:marker_0_0</description>"), byId);
        assertTrue(byId.contains("<gx:Tour>  <name>id</name>"), byId);

        // written in UTF-8, as its header declares (D-8)
        Path file = folder.resolve("results.kml");
        KmlExporter.write(file, kml);
        byte[] bytes = Files.readAllBytes(file);
        assertArrayEquals(kml.getBytes(StandardCharsets.UTF_8), bytes);
        String written = new String(bytes, StandardCharsets.ISO_8859_1);
        assertTrue(written.contains("SÃ£o Paulo"), "the a with tilde is the two UTF-8 bytes C3 A3");
        assertThrows(CancellationException.class, () -> KmlExporter.kml(source, index, rows(0, 1), columns, "name",
                true, row -> false, item -> false, () -> true));
    }

    @Test
    void theLeadShowsItsFirstMarkerAndItsFeature() throws IOException {
        GeoIndex index = GeoIndex.build(SourceSnapshot.current(sessions), candidates(0, 1, 2, 3, 4, 5), null, null);
        GeoLeadInfo chat = GeoLeadInfo.of(source, index, new ItemId(0, 1));
        assertEquals(new GeoLeadInfo(new ItemId(0, 1), "marker_0_1_0", List.of(), null), chat,
                "the navigation starts at the first marker of an item of several locations (D-1)");

        GeoLeadInfo line = GeoLeadInfo.of(source, index, new ItemId(0, 3));
        assertEquals("marker_0_3", line.leadPageId());
        assertEquals(List.of(), line.trailIds(), "its parent is no track");
        assertEquals("{\"type\":\"Feature\",\"id\":\"line\"}", line.featureJson());

        GeoLeadInfo folder = GeoLeadInfo.of(source, index, new ItemId(0, 4));
        assertNull(folder.leadPageId(), "a track folder has no location");
        assertEquals("[{\"type\":\"Feature\",\"id\":\"a\"},{\"type\":\"Feature\",\"id\":\"b\"}]",
                folder.featureJson(), "the features of the folder as strict JSON");

        GeoLeadInfo none = GeoLeadInfo.of(source, index, new ItemId(0, 2));
        assertEquals(new GeoLeadInfo(new ItemId(0, 2), null, List.of(), null), none);
        assertTrue(none.command().contains("track.hideLastFeature()"), "the feature of the previous lead goes (D-9)");
    }

    private static Document doc(int id, String name, String category, String created, String altitude,
            String feature, String parentId, String isTrack, String... locations) {
        Document doc = new Document();
        doc.add(new StoredField(BasicProps.ID, Integer.toString(id)));
        doc.add(new StoredField(BasicProps.NAME, name));
        doc.add(new StringField(BasicProps.CATEGORY, category, Store.YES));
        if (created != null) {
            doc.add(new StoredField(BasicProps.CREATED, created));
        }
        if (altitude != null) {
            doc.add(new StoredField(KmlExporter.ALTITUDE_FIELD, altitude));
        }
        if (feature != null) {
            doc.add(new StoredField(GeofileParser.FEATURE_STRING, feature));
        }
        if (parentId != null) {
            doc.add(new StoredField(BasicProps.PARENTID, parentId));
        }
        if (isTrack != null) {
            doc.add(new StoredField(GeofileParser.ISTRACK, isTrack));
        }
        for (String location : locations) {
            doc.add(new StringField(ExtraProperties.LOCATIONS, location, Store.YES));
        }
        return doc;
    }

    private static String placemark(String id, String name, String description, String point, String data,
            String created) {
        return "<Placemark><id>" + id + "</id><name>" + name + "</name><description>" + description
                + "</description>" + point + "<ExtendedData>" + data + "</ExtendedData><TimeSpan><begin>" + created
                + "</begin></TimeSpan></Placemark>";
    }

    private static String data(String name, String value) {
        return "<Data name=\"" + name + "\"><value>" + value + "</value></Data>";
    }

    private static String stop(String id, String longitude, String latitude) {
        return "<gx:FlyTo><gx:duration>5.0</gx:duration><gx:flyToMode>bounce</gx:flyToMode><LookAt><longitude>"
                + longitude + "</longitude><latitude>" + latitude + "</latitude><altitude>300</altitude>"
                + "<altitudeMode>relativeToGround</altitudeMode></LookAt></gx:FlyTo>"
                + "<gx:AnimatedUpdate><gx:duration>0.0</gx:duration><Update><targetHref/><Change> <Placemark targetId=\""
                + id + "\"><gx:balloonVisibility>1</gx:balloonVisibility></Placemark> </Change></Update>"
                + "</gx:AnimatedUpdate><gx:Wait><gx:duration>1.0</gx:duration></gx:Wait>"
                + "<gx:AnimatedUpdate><gx:duration>0.0</gx:duration><Update><targetHref/><Change> <Placemark targetId=\""
                + id + "\"><gx:balloonVisibility>0</gx:balloonVisibility></Placemark> </Change></Update>"
                + "</gx:AnimatedUpdate>";
    }

    private static String text(String key) {
        return Messages.getString(GeoMarkerBatches.GEO_BUNDLE, key);
    }

    private static List<IItemId> candidates(int... docs) {
        List<IItemId> ids = new ArrayList<>();
        for (int doc : docs) {
            ids.add(new iped.engine.data.ItemId(0, doc));
        }
        return ids;
    }

    private static MultiSearchResult rows(int... docs) {
        IItemId[] ids = candidates(docs).toArray(new IItemId[0]);
        return new MultiSearchResult(ids, new float[ids.length]);
    }

    private static List<ItemId> itemIds(Iterable<GeoItem> items) {
        List<ItemId> ids = new ArrayList<>();
        for (GeoItem item : items) {
            ids.add(item.itemId());
        }
        return ids;
    }
}
