package iped.rcp.core.export;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.engine.data.Item;
import iped.rcp.api.ItemId;
import iped.utils.FileInputStreamFactory;

/**
 * The triage mode of the legacy UI (task T191, parity inventory WS-10):
 * {@link TriageMode}, no case needed.
 * <ul>
 * <li>the mode is on when the system property {@code enableTriageGui} exists,
 * whatever its value, as the legacy {@code App.triageGui} reads it
 * ({@code App.java:199});</li>
 * <li>the suffix {@code _MD5_<hash>} goes where the legacy
 * {@code ExportFileTree.appendHashSuffixIfTriageMode} puts it
 * ({@code ExportFileTree.java:367-374}), checked against the legacy
 * expression itself for the names the exports write (the {@code .zip} in
 * lower case), also with a second {@code .zip} in the name or in a folder of
 * the path; with the extension in another case the legacy expression fails
 * and the RCP keeps the extension of the name (divergence DV-117);</li>
 * <li>the ZIP written by the export of the checked items is renamed to its
 * name with the MD5 of its bytes, the one the export gives; a rename that
 * fails leaves the file as it is.</li>
 * </ul>
 */
class TriageModeTest {

    /** The MD5 of the tests, as the exports give it: upper case. */
    private static final String HASH = "0123456789ABCDEF0123456789ABCDEF";

    @TempDir
    Path tmp;

    /** The value of the property before the test, or {@code null}, put back after it. */
    private String propertyBefore;

    @BeforeEach
    void recordTheProperty() {
        propertyBefore = System.getProperty(TriageMode.PROPERTY);
    }

    @AfterEach
    void putThePropertyBack() {
        if (propertyBefore == null) {
            System.clearProperty(TriageMode.PROPERTY);
        } else {
            System.setProperty(TriageMode.PROPERTY, propertyBefore);
        }
    }

    @Test
    void theModeIsOnWhenThePropertyExistsWithAnyValue() {
        System.clearProperty(TriageMode.PROPERTY);
        assertFalse(TriageMode.isOn(), "without the property");
        // -DenableTriageGui, without a value
        System.setProperty(TriageMode.PROPERTY, "");
        assertTrue(TriageMode.isOn(), "the property without a value");
        // the legacy reads only that the property exists
        System.setProperty(TriageMode.PROPERTY, "false");
        assertTrue(TriageMode.isOn(), "any value, \"false\" included");
        System.setProperty(TriageMode.PROPERTY, "true");
        assertTrue(TriageMode.isOn());
        System.clearProperty(TriageMode.PROPERTY);
        assertFalse(TriageMode.isOn(), "the property removed");
    }

    @Test
    void theSuffixGoesWhereTheLegacyPutsIt() throws IOException {
        Path folderWithZip = Files.createDirectories(tmp.resolve("old.zip").resolve("sub"));
        for (File zip : List.of(tmp.resolve("ExportedFiles.zip").toFile(), tmp.resolve("ArquivosExportados.zip").toFile(),
                tmp.resolve("backup.zip.zip").toFile(), tmp.resolve("with space.zip").toFile(),
                folderWithZip.resolve("tree.zip").toFile())) {
            File expected = new File(legacyName(zip, HASH));
            File suffixed = TriageMode.withHashSuffix(zip, HASH);
            assertEquals(expected.getAbsolutePath(), suffixed.getAbsolutePath(), "the legacy name of " + zip);
            assertEquals(zip.getAbsoluteFile().getParentFile(), suffixed.getParentFile(), "the folder of " + zip);
        }
        assertEquals("ExportedFiles_MD5_" + HASH + ".zip",
                TriageMode.withHashSuffix(new File("ExportedFiles.zip"), HASH).getName());
        assertEquals("backup.zip_MD5_" + HASH + ".zip",
                TriageMode.withHashSuffix(new File("backup.zip.zip"), HASH).getName(), "the last .zip, as the legacy");
    }

    /** DV-117: the extension in another case, which the legacy expression does not find. */
    @Test
    void anExtensionInAnotherCaseKeepsItsCase() throws IOException {
        File upper = tmp.resolve("Export.ZIP").toFile();
        assertEquals("Export_MD5_" + HASH + ".ZIP", TriageMode.withHashSuffix(upper, HASH).getName());
        assertEquals("Mixed_MD5_" + HASH + ".Zip", TriageMode.withHashSuffix(new File("Mixed.Zip"), HASH).getName());
        // the legacy expression on such a path fails (substring up to index -1)
        assertThrows(StringIndexOutOfBoundsException.class, () -> legacyName(upper, HASH));
        // and with a .zip in a folder of the path it takes that one, out of the folder of the file
        File inZipFolder = Files.createDirectories(tmp.resolve("x.zip")).resolve("Export.ZIP").toFile();
        assertEquals(tmp.resolve("x_MD5_" + HASH + ".zip").toFile().getAbsolutePath(), legacyName(inZipFolder, HASH));
        assertEquals(inZipFolder.getParentFile(), TriageMode.withHashSuffix(inZipFolder, HASH).getParentFile(),
                "the RCP keeps the file in its folder");
        // a name without the extension, which the exports never write, gets both
        assertEquals("plain_MD5_" + HASH + ".zip", TriageMode.withHashSuffix(new File("plain"), HASH).getName());
    }

    @Test
    void theZipOfTheCheckedItemsIsRenamedWithTheMd5OfItsBytes() throws IOException {
        Item first = fileItem("a.txt", new byte[] { 1, 2, 3 });
        Item second = fileItem("b.txt", new byte[] { 4, 5 });
        Map<ItemId, Item> items = Map.of(new ItemId(0, 0), first, new ItemId(0, 1), second);
        File chosen = tmp.resolve("ExportedFiles.zip").toFile();

        ItemZipExporter.Result result = ItemZipExporter.export(items::get, List.of(new ItemId(0, 0), new ItemId(0, 1)),
                chosen, ExportProgress.NONE);
        assertNull(result.failure());
        File renamed = TriageMode.appendHashSuffix(result.file(), result.md5());

        assertEquals("ExportedFiles_MD5_" + result.md5() + ".zip", renamed.getName());
        assertTrue(renamed.isFile(), "the ZIP under its new name");
        assertFalse(chosen.exists(), "nothing under the chosen name");
        assertEquals(result.md5(), md5(renamed.toPath()), "the suffix is the MD5 of the file");
        assertEquals(List.of(renamed.toPath()), files(), "a single file in the folder");
    }

    @Test
    void aRenameThatFailsLeavesTheFileAsItIs() throws IOException {
        File missing = tmp.resolve("gone.zip").toFile();
        assertEquals(missing, TriageMode.appendHashSuffix(missing, HASH), "the file keeps its name");
        assertEquals(List.of(), files(), "no file created");
    }

    /**
     * The new path of the legacy {@code appendHashSuffixIfTriageMode}, its
     * expression as it is ({@code ExportFileTree.java:370-372}).
     */
    private static String legacyName(File file, String hash) {
        String ext = ".zip";
        int idx = file.getAbsolutePath().lastIndexOf(ext);
        return new File(file.getAbsolutePath().substring(0, idx) + "_MD5_" + hash + ext).getAbsolutePath();
    }

    private Item fileItem(String name, byte[] bytes) throws IOException {
        Path source = Files.createDirectories(tmp.resolve("source"));
        Files.write(source.resolve(name), bytes);
        Item item = new Item();
        item.setName(name);
        item.setLength((long) bytes.length);
        item.setInputStreamFactory(new FileInputStreamFactory(source));
        item.setIdInDataSource(name);
        return item;
    }

    /** The files of the test folder, without the sources of the items. */
    private List<Path> files() throws IOException {
        try (Stream<Path> list = Files.list(tmp)) {
            return list.filter(Files::isRegularFile).sorted().toList();
        }
    }

    private static String md5(Path file) throws IOException {
        try {
            return HexFormat.of().withUpperCase()
                    .formatHex(MessageDigest.getInstance("MD5").digest(Files.readAllBytes(file)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
