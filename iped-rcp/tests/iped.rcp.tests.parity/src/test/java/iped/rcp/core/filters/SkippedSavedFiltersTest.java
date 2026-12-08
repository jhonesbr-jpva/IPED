package iped.rcp.core.filters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.IntPoint;
import org.apache.lucene.document.StringField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.FieldInfos;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.store.Directory;
import org.junit.jupiter.api.Test;

import iped.engine.config.AgeEstimationConfig;
import iped.engine.config.EnableTaskProperty;
import iped.engine.config.FaceRecognitionConfig;
import iped.engine.lucene.SlowCompositeReaderWrapper;
import iped.properties.ExtraProperties;
import iped.utils.UTF8Properties;

/**
 * Task T192 (inventory FI-10): the saved filters the list of the filters
 * panel leaves out, as the legacy filter combo skips them
 * ({@code FilterManager.registerSkipComboFilterCondition}, upstream #377):
 * "Files with Faces" only with the face recognition disabled and no
 * {@code face_count} field in the index, "Files with Child Faces" only with
 * the age estimation disabled and no {@code faceAge:labels} field, each
 * condition on its own; no other saved filter. The configuration is a set of
 * real {@link EnableTaskProperty} objects, as the configuration of the engine
 * registers them ({@code Configuration.java:207-208}), and the fields are
 * those of an index in memory read through the
 * {@link SlowCompositeReaderWrapper} of the engine, as {@code IPEDSource}
 * reads the index of a case. The copies of the reference case have no faces:
 * the list of the panel on the copy is {@code FiltersPanelTest}.
 */
class SkippedSavedFiltersTest {

    private static final String FACES = SkippedSavedFilters.FILES_WITH_FACES;
    private static final String CHILD_FACES = SkippedSavedFilters.FILES_WITH_CHILD_FACES;

    /**
     * Every combination of the two enable properties and of the two fields:
     * each filter is left out only with its own feature disabled and its own
     * field out of the index, whatever the other feature does.
     */
    @Test
    void eachFaceFilterIsLeftOutOnlyWithItsFeatureOffAndItsFieldOutOfTheIndex() throws IOException {
        int combinations = 0;
        for (boolean faceField : new boolean[] { false, true }) {
            for (boolean ageField : new boolean[] { false, true }) {
                FieldInfos fields = fieldsOf(faceField, ageField);
                assertEquals(faceField, fields.fieldInfo(ExtraProperties.FACE_COUNT) != null);
                assertEquals(ageField, fields.fieldInfo(ExtraProperties.FACE_AGE_LABELS) != null);
                for (boolean faces : new boolean[] { false, true }) {
                    for (boolean ages : new boolean[] { false, true }) {
                        Set<String> expected = new LinkedHashSet<>();
                        if (!faces && !faceField) {
                            expected.add(FACES);
                        }
                        if (!ages && !ageField) {
                            expected.add(CHILD_FACES);
                        }
                        String what = "face recognition " + on(faces) + ", age estimation " + on(ages) + ", "
                                + ExtraProperties.FACE_COUNT + (faceField ? " in" : " out of") + " the index, "
                                + ExtraProperties.FACE_AGE_LABELS + (ageField ? " in" : " out of") + " the index";
                        assertEquals(new ArrayList<>(expected),
                                new ArrayList<>(SkippedSavedFilters.of(configuration(faces, ages), fields)), what);
                        combinations++;
                    }
                }
            }
        }
        assertEquals(16, combinations);
    }

    /**
     * An enable property the configuration does not have counts as disabled,
     * as the {@code orElse(false)} of the legacy condition; a field that is
     * neither of the two face fields changes nothing.
     */
    @Test
    void anEnablePropertyTheConfigurationLacksCountsAsDisabled() throws IOException {
        FieldInfos withoutFaces = fieldsOf(false, false);
        assertEquals(List.of(FACES, CHILD_FACES),
                new ArrayList<>(SkippedSavedFilters.of(property -> null, withoutFaces)));
        assertEquals(List.of(FACES, CHILD_FACES),
                new ArrayList<>(SkippedSavedFilters.of(property -> null, FieldInfos.EMPTY)));
        Function<String, EnableTaskProperty> onlyFaces = property -> FaceRecognitionConfig.enableParam
                .equals(property) ? enabled(property, true) : null;
        assertEquals(List.of(CHILD_FACES), new ArrayList<>(SkippedSavedFilters.of(onlyFaces, withoutFaces)));
    }

    /**
     * The two names are those of the default filters the processing copies to
     * every case ({@code conf/DefaultFilters.txt}), whose expressions list the
     * items by the two fields; the other default filters are never left out.
     */
    @Test
    void theNamesAreThoseOfTheDefaultFiltersOfTheFaces() throws IOException {
        Path file = findDefaultFilters();
        assertNotNull(file, "iped-app/resources/config/conf/DefaultFilters.txt not found from the working directory");
        UTF8Properties defaults = new UTF8Properties();
        defaults.load(file.toFile());
        assertTrue(defaults.getProperty(FACES, "").contains("face\\_count"),
                "the default filter '" + FACES + "': " + defaults.getProperty(FACES));
        assertTrue(defaults.getProperty(CHILD_FACES, "").contains("faceAge\\:labels"),
                "the default filter '" + CHILD_FACES + "': " + defaults.getProperty(CHILD_FACES));

        Set<String> skipped = SkippedSavedFilters.of(configuration(false, false), FieldInfos.EMPTY);
        int listed = 0;
        for (Object name : defaults.keySet()) {
            if (!skipped.contains(name)) {
                listed++;
            }
        }
        assertEquals(defaults.size() - 2, listed, "only the two filters of the faces are left out");
        assertEquals(Set.of(), SkippedSavedFilters.of(configuration(true, true), FieldInfos.EMPTY),
                "nothing left out with both features on");
    }

    // ------------------------------------------------------------------

    /** The enable properties of the two face features, as the configuration of the engine registers them. */
    private static Function<String, EnableTaskProperty> configuration(boolean faces, boolean ages) {
        Map<String, EnableTaskProperty> properties = new HashMap<>();
        properties.put(FaceRecognitionConfig.enableParam, enabled(FaceRecognitionConfig.enableParam, faces));
        properties.put(AgeEstimationConfig.enableParam, enabled(AgeEstimationConfig.enableParam, ages));
        return properties::get;
    }

    private static EnableTaskProperty enabled(String name, boolean enabled) {
        EnableTaskProperty property = new EnableTaskProperty(name);
        property.setEnabled(enabled);
        return property;
    }

    /**
     * The fields of an index in memory with two segments: one item without
     * faces and, in the second commit, one with the fields asked for, as the
     * face recognition and the age estimation index them (a count of faces,
     * labels of ages).
     */
    private static FieldInfos fieldsOf(boolean faceCount, boolean ageLabels) throws IOException {
        try (Directory directory = new ByteBuffersDirectory();
                IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig())) {
            Document plain = new Document();
            plain.add(new StringField("name", "plain.txt", Field.Store.YES));
            writer.addDocument(plain);
            writer.commit();
            Document faces = new Document();
            faces.add(new StringField("name", "faces.jpg", Field.Store.YES));
            if (faceCount) {
                faces.add(new IntPoint(ExtraProperties.FACE_COUNT, 2));
            }
            if (ageLabels) {
                faces.add(new StringField(ExtraProperties.FACE_AGE_LABELS, "child", Field.Store.YES));
            }
            writer.addDocument(faces);
            writer.commit();
            try (DirectoryReader reader = DirectoryReader.open(writer)) {
                return SlowCompositeReaderWrapper.wrap(reader).getFieldInfos();
            }
        }
    }

    private static String on(boolean enabled) {
        return enabled ? "on" : "off";
    }

    /** Walks up from the working directory to the source tree (as the catalog tests find the catalogs). */
    private static Path findDefaultFilters() {
        Path base = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (base != null) {
            Path file = base.resolve("iped-app/resources/config/conf/DefaultFilters.txt");
            if (Files.isRegularFile(file)) {
                return file;
            }
            base = base.getParent();
        }
        return null;
    }
}
