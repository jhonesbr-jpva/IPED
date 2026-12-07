package iped.rcp.core.export;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.engine.task.index.IndexItem;
import iped.engine.util.Util;

/**
 * The choice of the properties the CSV exports write (task T152, parity
 * inventory EX-01 and EX-08): {@link PropertySelection} keeps it in the
 * legacy file of {@code ColumnsSelectUI} (a serialized {@link TreeSet} of
 * legacy names), so the RCP reads what the Swing UI saved and the other way
 * round; an empty choice writes nothing; a file of another content, or a
 * broken one, reads as no choice, and the broken file is closed.
 */
class PropertySelectionTest {

    @TempDir
    Path tmp;

    @Test
    void theChoiceIsTheLegacyFile() throws Exception {
        File file = tmp.resolve("selectedProps.dat").toFile();
        PropertySelection.save(file, List.of(IndexItem.PATH, IndexItem.NAME, "marcador"));

        // the legacy reads it with Util.readObject and casts it to a set
        Object legacy = Util.readObject(file.getAbsolutePath());
        assertEquals(new TreeSet<>(Set.of(IndexItem.NAME, IndexItem.PATH, "marcador")), legacy);
        assertEquals(TreeSet.class, legacy.getClass());

        // and the RCP reads what the legacy writes (Util.writeObject)
        File written = tmp.resolve("legacy.dat").toFile();
        Util.writeObject(new TreeSet<>(Set.of(IndexItem.HASH, IndexItem.LENGTH)), written.getAbsolutePath());
        assertEquals(new TreeSet<>(Set.of(IndexItem.HASH, IndexItem.LENGTH)), PropertySelection.load(written));
    }

    @Test
    void anEmptyChoiceWritesNothing() throws IOException {
        File file = tmp.resolve("none.dat").toFile();
        PropertySelection.save(file, List.of());
        assertFalse(file.exists());
        assertTrue(PropertySelection.load(file).isEmpty(), "no file is no choice");
    }

    @Test
    void anotherContentOrABrokenFileIsNoChoice() throws IOException {
        File other = tmp.resolve("other.dat").toFile();
        Util.writeObject(new ArrayList<>(List.of(IndexItem.NAME)), other.getAbsolutePath());
        assertTrue(PropertySelection.load(other).isEmpty(), "the filter admits only a set of strings");

        File broken = tmp.resolve("broken.dat").toFile();
        Files.write(broken.toPath(), new byte[] { 1, 2, 3 });
        assertTrue(PropertySelection.load(broken).isEmpty());
        // not left open (on Windows an open file cannot be deleted): the
        // legacy Util.readObject leaves a file without the serialization
        // header open
        assertTrue(broken.delete(), "the broken file was left open");
    }
}
