package iped.rcp.tests.parity;

import java.nio.ByteBuffer;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import iped.engine.data.Item;
import iped.engine.search.SimilarFacesSearch;

/**
 * Synthetic items with the data of the face recognition (task T094), for the
 * similar faces tests that need no case: the encodings as the engine reads
 * them ({@code SimilarFacesSearch.convToFloatVec}: {@value #DIMENSIONS}
 * big-endian floats) and the locations as {@code [top, right, bottom, left]}
 * texts. Two encodings of the same seed whose deltas differ by a few
 * hundredths are the same person for the default distance of the engine (0.5);
 * two seeds are always different people.
 *
 * <p>
 * {@link Item#setExtraAttribute} also records the attribute name in a set of
 * the engine shared by the whole JVM, which the reading of the stored
 * documents consults: tests take a {@link #attributeNames() snapshot} first
 * and {@link #forgetNewFaceAttributes forget} the face names they added.
 */
public final class FaceFixtures {

    /** Dimensions of a face encoding of the face recognition. */
    public static final int DIMENSIONS = 128;

    /** Locations of the three faces of {@link #match()}. */
    public static final List<String> LOCATIONS = List.of("[10, 60, 70, 5]", "[100, 160, 170, 90]",
            "[200, 260, 270, 190]");

    private FaceFixtures() {
    }

    /** The encoding of the face {@code seed}, every dimension shifted by {@code delta}. */
    public static byte[] encoding(int seed, float delta) {
        ByteBuffer buffer = ByteBuffer.allocate(DIMENSIONS * Float.BYTES);
        for (int i = 0; i < DIMENSIONS; i++) {
            buffer.putFloat((float) Math.sin(seed * 31 + i) * 0.5f + delta);
        }
        return buffer.array();
    }

    /** A reference image with faces 0 and 1. */
    public static Item reference() {
        return item("reference.jpg", List.of(encoding(0, 0), encoding(1, 0)), null);
    }

    /**
     * An image with three faces at {@link #LOCATIONS}: the first and the third
     * are faces 0 and 1 of {@link #reference()}, the second is someone else.
     */
    public static Item match() {
        return item("match.jpg", List.of(encoding(0, 0.01f), encoding(2, 0), encoding(1, 0.02f)), LOCATIONS);
    }

    /** An item with the given face encodings and locations ({@code null}: absent). */
    public static Item item(String name, Object encodings, Object locations) {
        Item item = new Item();
        item.setName(name);
        if (encodings != null) {
            item.setExtraAttribute(SimilarFacesSearch.FACE_FEATURES, encodings);
        }
        if (locations != null) {
            item.setExtraAttribute(SimilarFacesSearch.FACE_LOCATIONS, locations);
        }
        return item;
    }

    /** A copy of the names in the shared set of extra attributes of the engine. */
    public static Set<String> attributeNames() {
        synchronized (Item.getAllExtraAttributes()) {
            return new HashSet<>(Item.getAllExtraAttributes());
        }
    }

    /** Removes the face attribute names that were not in {@code before} from the shared set. */
    public static void forgetNewFaceAttributes(Set<String> before) {
        for (String name : List.of(SimilarFacesSearch.FACE_FEATURES, SimilarFacesSearch.FACE_LOCATIONS)) {
            if (!before.contains(name)) {
                Item.getAllExtraAttributes().remove(name);
            }
        }
    }
}
