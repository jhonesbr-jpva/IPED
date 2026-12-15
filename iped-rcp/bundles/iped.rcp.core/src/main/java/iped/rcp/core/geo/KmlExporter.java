package iped.rcp.core.geo;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.IntPredicate;
import java.util.function.Predicate;

import org.apache.lucene.document.Document;
import org.apache.lucene.store.AlreadyClosedException;
import org.apache.tika.metadata.Metadata;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.MultiSearchResult;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.SessionClosedException;
import iped.utils.DateUtil;
import iped.utils.SimpleHTMLEncoder;

/**
 * The KML of the geo-referenced items of the active result (task T137;
 * inventory MP-11; defect D-8 of research R15.7 corrected): a port of the
 * legacy {@code GetResultsKMLWorker.doInBackground} and
 * {@code generateLocationKML} ({@code GetResultsKMLWorker.java:56-265}), which
 * the "Export KML" of the map toolbar saves ({@code KMLResult.saveKML},
 * {@code KMLResult.java:54-77}).
 *
 * <p>
 * The same document as the legacy one, text for text: the rows of the result
 * in the order of the table, a {@code Placemark} for each location of each
 * geo-referenced row ({@code marker_<source>_<id>}, or
 * {@code marker_<source>_<id>_<n>} for location {@code n} of an item of
 * several), named by the item, described by the column of the sort and its
 * value (or the id of the placemark when the order is the id), with the
 * altitude when the item has {@value #ALTITUDE_FIELD}, the columns as
 * {@code ExtendedData} with {@code checked} and {@code selected}, the creation
 * date in a {@code TimeSpan} (in GMT; {@code null} for an item without one,
 * as the legacy writes it), and the tour of the placemarks in a
 * {@code gx:Tour} named by the order ({@link GeoMarkerBatches#tourOrderLabel}).
 * The texts of the document come from the catalog of the legacy map
 * ({@value GeoMarkerBatches#GEO_BUNDLE}).
 *
 * <p>
 * The columns are the fields of the visible columns of the results table
 * without the pseudo-columns of the score, the bookmarks and the check box
 * ({@link #exportedColumns}); the legacy takes its loaded columns without the
 * first two, the score and the bookmark ones of its default layout
 * ({@code KMLResult.java:66-67}).
 *
 * <p>
 * The file is written in UTF-8, as its header declares ({@link #write},
 * defect D-8 corrected, divergence DV-97); the legacy wrote it in the default
 * charset of the JVM ({@code new FileWriter(f)}, {@code KMLResult.java:63-65}).
 *
 * <p>
 * No toolkit, no state: any thread; blocking (it reads the documents of the
 * geo-referenced rows), so in a cancelable Job of the caller.
 */
public final class KmlExporter {

    /** The stored field of the altitude (legacy {@code GetResultsKMLWorker.resolveAltitude}). */
    public static final String ALTITUDE_FIELD = ExtraProperties.COMMON_META_PREFIX + Metadata.ALTITUDE.getName();

    /** The prefix of the pseudo-fields of the results table ({@code ResultSorter.FIELD_*}). */
    static final String PSEUDO_FIELD_PREFIX = "$"; //$NON-NLS-1$

    /** Rows of the result between two checks of the cancel. */
    private static final int CHECK_EVERY = 4096;

    private KmlExporter() {
    }

    /**
     * The columns of the KML for the fields of the visible columns of the
     * results table, in their order: without the pseudo-columns (the score,
     * the bookmarks, the check box).
     */
    public static List<String> exportedColumns(List<String> visibleFields) {
        List<String> columns = new ArrayList<>();
        if (visibleFields != null) {
            for (String field : visibleFields) {
                if (field != null && !field.startsWith(PSEUDO_FIELD_PREFIX)) {
                    columns.add(field);
                }
            }
        }
        return columns;
    }

    /**
     * The KML of the geo-referenced rows of {@code rows}.
     *
     * @param source      the source of the rows
     * @param index       the geo-referenced items of {@code source}
     *                    ({@link GeoIndex}): the rows it has are exported
     * @param rows        the active result, in the order of the table
     * @param columns     the columns of the {@code ExtendedData}
     *                    ({@link #exportedColumns})
     * @param sortField   the field of the sort of the result set, or
     *                    {@code null} for the order of the engine
     * @param ascending   the direction of that sort
     * @param selectedRow whether a row of the table is selected
     * @param checked     whether an item is checked (the bookmarks of the case)
     * @param canceled    the cancel of the caller (a Job), checked between rows
     * @throws CancellationException  when {@code canceled} says so
     * @throws SessionClosedException when the source closed meanwhile (a
     *                                cancellation)
     * @throws IOException            when a document cannot be read
     */
    public static String kml(IPEDMultiSource source, GeoIndex index, MultiSearchResult rows, List<String> columns,
            String sortField, boolean ascending, IntPredicate selectedRow, Predicate<IItemId> checked,
            BooleanSupplier canceled) throws IOException {
        String column = GeoMarkerBatches.sortColumn(sortField);
        boolean descending = GeoMarkerBatches.isDescending(sortField, ascending);
        List<String> exported = columns == null ? List.of() : List.copyOf(columns);

        StringBuilder tour = new StringBuilder();
        StringBuilder kml = new StringBuilder();
        kml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"); //$NON-NLS-1$
        kml.append("<kml xmlns=\"http://www.opengis.net/kml/2.2\" xmlns:gx=\"http://www.google.com/kml/ext/2.2\" >"); //$NON-NLS-1$
        kml.append("<Document>"); //$NON-NLS-1$
        kml.append("<name>").append(text("KMLResult.SearchResults")).append("</name>"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        kml.append("<open>1</open>"); //$NON-NLS-1$
        kml.append("<description>").append(text("KMLResult.SearchResultsDescription")).append("</description>"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        kml.append("<Style id=\"basico\"><BalloonStyle><![CDATA[ $[name] <br/> $[description] <br/> ") //$NON-NLS-1$
                .append(text("KMLResult.ShowInTree")).append("]]></BalloonStyle></Style>"); //$NON-NLS-1$ //$NON-NLS-2$
        kml.append("<Folder>"); //$NON-NLS-1$
        kml.append("<name>").append(text("KMLResult.Results")).append("</name>"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

        SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT); //$NON-NLS-1$
        dateFormat.setTimeZone(TimeZone.getTimeZone("GMT")); //$NON-NLS-1$
        try {
            int length = rows == null ? 0 : rows.getLength();
            for (int row = 0; row < length; row++) {
                if (row % CHECK_EVERY == 0 && canceled != null && canceled.getAsBoolean()) {
                    throw new CancellationException("The KML export was canceled"); //$NON-NLS-1$
                }
                IItemId item = rows.getItem(row);
                if (index == null || index.get(item) == null) {
                    continue;
                }
                int luceneId = source.getLuceneId(item);
                if (luceneId < 0) {
                    continue;
                }
                Document doc = source.getSearcher().doc(luceneId);
                String altitude = doc.get(ALTITUDE_FIELD);
                String[] locations = doc.getValues(ExtraProperties.LOCATIONS);
                boolean isChecked = checked != null && checked.test(item);
                boolean isSelected = selectedRow != null && selectedRow.test(row);
                for (int location = 0; location < locations.length; location++) {
                    String[] parts = locations[location].split(";"); //$NON-NLS-1$
                    if (parts.length < 2) {
                        continue;
                    }
                    String id = GeoMarkerBatches.PAGE_ID_PREFIX + item.getSourceId() + "_" + item.getId() //$NON-NLS-1$
                            + (locations.length == 1 ? "" : "_" + location); //$NON-NLS-1$ //$NON-NLS-2$
                    placemark(kml, tour, doc, column, exported, id, parts[0].trim(), parts[1].trim(), altitude,
                            isChecked, isSelected, dateFormat);
                }
            }
        } catch (AlreadyClosedException e) {
            throw new SessionClosedException("The source closed while the KML was written", e); //$NON-NLS-1$
        }
        kml.append("</Folder>"); //$NON-NLS-1$

        kml.append("<gx:Tour>"); //$NON-NLS-1$
        kml.append("  <name>").append(column).append(descending ? GeoMarkerBatches.DESCENDING_SUFFIX : "") //$NON-NLS-1$ //$NON-NLS-2$
                .append("</name>"); //$NON-NLS-1$
        kml.append("  <gx:Playlist>"); //$NON-NLS-1$
        kml.append(tour);
        kml.append("  </gx:Playlist>"); //$NON-NLS-1$
        kml.append("</gx:Tour>"); //$NON-NLS-1$

        kml.append("</Document>"); //$NON-NLS-1$
        kml.append("</kml>"); //$NON-NLS-1$
        return kml.toString();
    }

    /**
     * Writes {@code kml} to {@code file} in UTF-8, the charset its header
     * declares (defect D-8 corrected), replacing the file.
     */
    public static void write(Path file, String kml) throws IOException {
        Files.writeString(file, kml, StandardCharsets.UTF_8);
    }

    /** One placemark and its stop in the tour (legacy {@code generateLocationKML}, {@code :188-265}). */
    private static void placemark(StringBuilder kml, StringBuilder tour, Document doc, String column,
            List<String> columns, String id, String latitude, String longitude, String altitude, boolean checked,
            boolean selected, SimpleDateFormat dateFormat) {
        kml.append("<Placemark>"); //$NON-NLS-1$
        kml.append("<id>").append(id).append("</id>"); //$NON-NLS-1$ //$NON-NLS-2$
        kml.append("<name>").append(html(doc.get(BasicProps.NAME))).append("</name>"); //$NON-NLS-1$ //$NON-NLS-2$
        if (!BasicProps.ID.equals(column)) {
            kml.append("<description>").append(html(column)).append(':').append(html(doc.get(column))) //$NON-NLS-1$
                    .append("</description>"); //$NON-NLS-1$
        } else {
            kml.append("<description>").append(html(column)).append(':').append(html(id)).append("</description>"); //$NON-NLS-1$ //$NON-NLS-2$
        }

        if (altitude == null) {
            kml.append("<Point><coordinates>").append(longitude).append(',').append(latitude) //$NON-NLS-1$
                    .append(",0</coordinates></Point>"); //$NON-NLS-1$
        } else {
            kml.append("<Point><altitudemode>absolute</altitudemode><extrude>1</extrude><coordinates>") //$NON-NLS-1$
                    .append(longitude).append(',').append(latitude).append(',').append(altitude)
                    .append("</coordinates></Point>"); //$NON-NLS-1$
        }

        tour.append("<gx:FlyTo>") //$NON-NLS-1$
                .append("<gx:duration>5.0</gx:duration>") //$NON-NLS-1$
                .append("<gx:flyToMode>bounce</gx:flyToMode>") //$NON-NLS-1$
                .append("<LookAt>") //$NON-NLS-1$
                .append("<longitude>").append(longitude).append("</longitude>") //$NON-NLS-1$ //$NON-NLS-2$
                .append("<latitude>").append(latitude).append("</latitude>") //$NON-NLS-1$ //$NON-NLS-2$
                .append("<altitude>300</altitude>") //$NON-NLS-1$
                .append("<altitudeMode>relativeToGround</altitudeMode>") //$NON-NLS-1$
                .append("</LookAt>") //$NON-NLS-1$
                .append("</gx:FlyTo>") //$NON-NLS-1$
                .append("<gx:AnimatedUpdate><gx:duration>0.0</gx:duration><Update><targetHref/><Change>") //$NON-NLS-1$
                .append(" <Placemark targetId=\"").append(id) //$NON-NLS-1$
                .append("\"><gx:balloonVisibility>1</gx:balloonVisibility></Placemark>") //$NON-NLS-1$
                .append(" </Change></Update></gx:AnimatedUpdate>") //$NON-NLS-1$
                .append("<gx:Wait><gx:duration>1.0</gx:duration></gx:Wait>") //$NON-NLS-1$
                .append("<gx:AnimatedUpdate><gx:duration>0.0</gx:duration><Update><targetHref/><Change>") //$NON-NLS-1$
                .append(" <Placemark targetId=\"").append(id) //$NON-NLS-1$
                .append("\"><gx:balloonVisibility>0</gx:balloonVisibility></Placemark>") //$NON-NLS-1$
                .append(" </Change></Update></gx:AnimatedUpdate>"); //$NON-NLS-1$

        kml.append("<ExtendedData>"); //$NON-NLS-1$
        for (String field : columns) {
            if (!BasicProps.ID.equals(field)) {
                kml.append("<Data name=\"").append(html(field)).append("\"><value>").append(html(doc.get(field))) //$NON-NLS-1$ //$NON-NLS-2$
                        .append("</value></Data>"); //$NON-NLS-1$
            } else {
                kml.append("<Data name=\"").append(BasicProps.ID).append("\"><value>").append(id) //$NON-NLS-1$ //$NON-NLS-2$
                        .append("</value></Data>"); //$NON-NLS-1$
            }
        }
        kml.append("<Data name=\"checked\"><value>").append(checked).append("</value></Data>"); //$NON-NLS-1$ //$NON-NLS-2$
        kml.append("<Data name=\"selected\"><value>").append(selected).append("</value></Data>"); //$NON-NLS-1$ //$NON-NLS-2$
        kml.append("</ExtendedData>"); //$NON-NLS-1$

        String created = doc.get(BasicProps.CREATED);
        if (created != null && !created.isEmpty()) {
            try {
                created = dateFormat.format(DateUtil.stringToDate(created)) + "Z"; //$NON-NLS-1$
            } catch (ParseException e) {
                created = ""; //$NON-NLS-1$
            }
        }
        // an item without a creation date gets the text "null", as in the legacy
        kml.append("<TimeSpan><begin>").append(created).append("</begin></TimeSpan>"); //$NON-NLS-1$ //$NON-NLS-2$

        kml.append("</Placemark>"); //$NON-NLS-1$
    }

    /** The legacy {@code htmlFormat}: HTML-encoded, {@code ""} for {@code null}. */
    private static String html(String text) {
        return text == null ? "" : SimpleHTMLEncoder.htmlEncode(text); //$NON-NLS-1$
    }

    /** A text of the catalog of the legacy map. */
    private static String text(String key) {
        return Messages.getString(GeoMarkerBatches.GEO_BUNDLE, key);
    }
}
