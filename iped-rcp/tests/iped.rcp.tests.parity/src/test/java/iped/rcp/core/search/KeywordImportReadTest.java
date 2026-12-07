package iped.rcp.core.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.engine.util.Util;

/**
 * "Import keywords" of the results context menu (task T153, inventory BU-06;
 * review fix): {@link KeywordImport#readKeywords} reads a list file as the
 * legacy {@code KeywordListImporter} does, through the legacy reader itself
 * ({@code Util.loadKeywords} with the default charset of the legacy UI, UTF-8
 * on Java 21): the lines trimmed, the blank ones dropped, every line
 * terminator, a byte order mark kept as the legacy keeps it, and bytes that
 * are not UTF-8 (a list saved as Windows-1252) replaced instead of failing the
 * whole list.
 */
class KeywordImportReadTest {

    /** The charset the legacy UI reads the list with: its default charset, UTF-8 since Java 18. */
    private static final String LEGACY_CHARSET = "UTF-8";

    @TempDir
    Path tmp;

    @Test
    void aUtf8ListReadsAsTheLegacyReaderReadsIt() throws IOException {
        Path list = write("utf8.txt", "  palavra  \r\nação\n\n   \r\nfim\rúltima".getBytes(StandardCharsets.UTF_8));

        List<String> keywords = KeywordImport.readKeywords(list);

        assertEquals(List.of("palavra", "ação", "fim", "última"), keywords);
        assertEquals(Util.loadKeywords(list.toString(), LEGACY_CHARSET), keywords);
    }

    @Test
    void aWindows1252ListIsReadWithReplacementsAsTheLegacyReaderReadsIt() throws IOException {
        Path list = write("cp1252.txt", "type:pdf\r\nação\r\nfim\r\n".getBytes(Charset.forName("windows-1252")));

        List<String> keywords = KeywordImport.readKeywords(list);

        assertEquals(Util.loadKeywords(list.toString(), LEGACY_CHARSET), keywords);
        assertEquals(3, keywords.size());
        assertEquals("type:pdf", keywords.get(0));
        assertTrue(keywords.get(1).contains("�"), keywords.get(1));
        assertEquals("fim", keywords.get(2));
    }

    @Test
    void aByteOrderMarkStaysAsTheLegacyReaderKeepsIt() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.write(new byte[] { (byte) 0xEF, (byte) 0xBB, (byte) 0xBF });
        bytes.write("first\r\nsecond\r\n".getBytes(StandardCharsets.UTF_8));
        Path list = write("bom.txt", bytes.toByteArray());

        assertEquals(Util.loadKeywords(list.toString(), LEGACY_CHARSET), KeywordImport.readKeywords(list));
    }

    private Path write(String name, byte[] content) throws IOException {
        Path file = tmp.resolve(name);
        Files.write(file, content);
        return file;
    }
}
