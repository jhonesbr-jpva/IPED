package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Date;
import java.util.List;
import java.util.TreeSet;

import org.apache.commons.compress.archivers.zip.X000A_NTFS;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The comparator of the T152 export parity ({@link ExportGoldenDiff}) on
 * synthetic outputs: what it accepts (the same files, an undated file written
 * at another time, ZIP entries with another DOS time, a page with other
 * texts) and what it reports (a missing, extra or changed file, another item
 * date, a ZIP entry with another content or date, the first different line of
 * a text file, other links or rows of a report page, and since task T190 other
 * names of the item properties of a page), with the cap of the lines per leg,
 * and that the case folder of a report output is not compared.
 */
class ExportGoldenDiffTest {

    private static final long DATED = 1_600_000_000_000L; // 2020-09-13

    @TempDir
    Path tmp;

    @Test
    void sameFoldersAndUndatedFilesWrittenAtOtherTimesMatch() throws IOException {
        Path golden = tmp.resolve("golden");
        Path rcp = tmp.resolve("rcp");
        for (Path root : List.of(golden, rcp)) {
            file(root.resolve("a/one.txt"), "one", DATED);
            file(root.resolve("two.txt"), "two", -1);
            Files.createDirectories(root.resolve("empty"));
        }
        // a later export of an undated item: another write time
        Files.setLastModifiedTime(rcp.resolve("two.txt"), FileTime.fromMillis(System.currentTimeMillis() + 5_000));
        Files.setAttribute(rcp.resolve("two.txt"), "basic:creationTime",
                FileTime.fromMillis(System.currentTimeMillis() + 5_000));

        ExportGoldenDiff diff = new ExportGoldenDiff();
        diff.compareFolders("leg", golden, rcp);

        assertEquals(List.of(), diff.differences());
    }

    @Test
    void folderDifferencesAreReported() throws IOException {
        Path golden = tmp.resolve("golden");
        Path rcp = tmp.resolve("rcp");
        file(golden.resolve("only-swing.txt"), "x", DATED);
        file(rcp.resolve("only-rcp.txt"), "x", DATED);
        file(golden.resolve("bytes.txt"), "abc", DATED);
        file(rcp.resolve("bytes.txt"), "abd", DATED);
        file(golden.resolve("date.txt"), "d", DATED);
        file(rcp.resolve("date.txt"), "d", DATED + 1);
        file(golden.resolve("undated.txt"), "u", DATED);
        file(rcp.resolve("undated.txt"), "u", -1);

        ExportGoldenDiff diff = new ExportGoldenDiff();
        diff.compareFolders("leg", golden, rcp);

        String all = String.join("\n", diff.differences());
        assertTrue(all.contains("leg: missing in the RCP export: only-swing.txt"), all);
        assertTrue(all.contains("leg: not in the Swing export: only-rcp.txt"), all);
        assertTrue(all.contains("bytes.txt: other bytes (MD5)"), all);
        assertTrue(all.contains("date.txt: modified " + DATED + " in the Swing export, " + (DATED + 1)), all);
        assertTrue(all.contains("undated.txt: dated " + DATED + " in the Swing export, undated in the RCP one"), all);
        assertEquals(5, diff.differences().size(), all);
    }

    @Test
    void theLinesOfALegAreCapped() throws IOException {
        Path golden = tmp.resolve("golden");
        Path rcp = Files.createDirectories(tmp.resolve("rcp"));
        for (int i = 0; i < ExportGoldenDiff.MAX_PER_LEG + 5; i++) {
            file(golden.resolve("f" + i), "x", DATED);
        }

        ExportGoldenDiff diff = new ExportGoldenDiff();
        diff.compareFolders("leg", golden, rcp);

        assertEquals(ExportGoldenDiff.MAX_PER_LEG + 1, diff.differences().size());
        assertEquals("leg: ... 5 more differences", diff.differences().get(ExportGoldenDiff.MAX_PER_LEG));
    }

    @Test
    void zipEntriesAreComparedWithoutTheirDosTime() throws IOException {
        Path golden = zip(tmp.resolve("golden.zip"), 0, "content", DATED);
        Path same = zip(tmp.resolve("same.zip"), 86_400_000L, "content", DATED);
        Path otherContent = zip(tmp.resolve("content.zip"), 0, "other!!", DATED);
        Path otherDate = zip(tmp.resolve("date.zip"), 0, "content", DATED + 1);

        ExportGoldenDiff diff = new ExportGoldenDiff();
        diff.compareZips("same", golden, same);
        assertEquals(List.of(), diff.differences());

        diff.compareZips("content", golden, otherContent);
        diff.compareZips("date", golden, otherDate);
        String all = String.join("\n", diff.differences());
        assertTrue(all.contains("content: entry 1: Swing 1/a.txt size=7 crc="), all);
        assertTrue(all.contains("date: entry 1: Swing 1/a.txt"), all);
        assertTrue(all.contains("ntfs[m=" + (DATED + 1)), all);
        assertEquals(2, diff.differences().size(), all);
    }

    @Test
    void textFilesAreComparedByteForByte() throws IOException {
        Path golden = Files.writeString(tmp.resolve("golden.csv"), "\"A\";\r\n\"1\";\r\n\"2\";\r\n",
                StandardCharsets.UTF_8);
        Path same = Files.writeString(tmp.resolve("same.csv"), "\"A\";\r\n\"1\";\r\n\"2\";\r\n",
                StandardCharsets.UTF_8);
        Path otherLine = Files.writeString(tmp.resolve("line.csv"), "\"A\";\r\n\"1\";\r\n\"3\";\r\n",
                StandardCharsets.UTF_8);
        Path otherBreaks = Files.writeString(tmp.resolve("breaks.csv"), "\"A\";\n\"1\";\n\"2\";\n",
                StandardCharsets.UTF_8);

        ExportGoldenDiff diff = new ExportGoldenDiff();
        diff.compareBytes("same", golden, same);
        assertEquals(List.of(), diff.differences());

        diff.compareBytes("line", golden, otherLine);
        diff.compareBytes("breaks", golden, otherBreaks);
        assertEquals(List.of("line: line 3: Swing '\"2\";' | RCP '\"3\";'",
                "breaks: same lines, other bytes (line breaks or BOM): 18 bytes in the Swing file, 15 in the RCP one"),
                diff.differences());
    }

    @Test
    void reportsAreComparedInStructure() throws IOException {
        Path golden = tmp.resolve("golden");
        Path rcp = tmp.resolve("rcp");
        Files.createDirectories(golden.resolve("files"));
        Files.createDirectories(rcp.resolve("files"));
        Files.writeString(golden.resolve("report.htm"),
                "<html>made 01/01<a href=\"files/a.txt\">a</a><img src='thumbs/a.jpg'><table><tr><td>1</td></tr></table>",
                StandardCharsets.UTF_8);
        Files.writeString(rcp.resolve("report.htm"),
                "<html>made 02/02<A HREF=\"files/a.txt\">a</A><img src='thumbs/a.jpg'><table><tr><td>1</td></tr></table>",
                StandardCharsets.UTF_8);
        Files.writeString(golden.resolve("files/a.txt"), "a", StandardCharsets.UTF_8);
        Files.writeString(rcp.resolve("files/a.txt"), "a", StandardCharsets.UTF_8);

        ExportGoldenDiff diff = new ExportGoldenDiff();
        diff.compareReports("report", golden, rcp);
        assertEquals(List.of(), diff.differences(), "other texts, same structure");

        Files.writeString(rcp.resolve("report.htm"),
                "<html><img src='thumbs/a.jpg'><a href=\"files/a.txt\">a</a><table><tr><td>1</td></tr><tr></tr></table>",
                StandardCharsets.UTF_8);
        Files.writeString(rcp.resolve("files/a.txt"), "b", StandardCharsets.UTF_8);
        Files.writeString(rcp.resolve("extra.htm"), "<html>", StandardCharsets.UTF_8);
        diff.compareReports("report", golden, rcp);
        String all = String.join("\n", diff.differences());
        assertTrue(all.contains("report.htm: 2 links in the Swing page, 2 in the RCP one; first difference at link 0:"
                + " Swing 'files/a.txt' | RCP 'thumbs/a.jpg'"), all);
        assertTrue(all.contains("report.htm: 1 table rows in the Swing page, 2 in the RCP one"), all);
        assertTrue(all.contains("files/a.txt: other bytes in the RCP report"), all);
        assertTrue(all.contains("not in the Swing report: extra.htm"), all);
        assertEquals(4, diff.differences().size(), all);
    }

    /**
     * Task T190: the names of the item properties of a page are part of the
     * structure (other values are not), and the case folder of a report output
     * is not compared.
     */
    @Test
    void reportsShowTheSamePropertiesOfTheItems() throws IOException {
        Path golden = tmp.resolve("golden");
        Path rcp = tmp.resolve("rcp");
        String item = "<div class=\"row\"><span class=\"bkmkColLeft bkmkValue labelBorderless clrBkgrnd\""
                + " width=\"100%%\" border=\"1\">%s</span><span class=\"bkmkColRight bkmkValue\">%s</span></div>\n";
        Files.createDirectories(golden.resolve("relatorio"));
        Files.createDirectories(rcp.resolve("relatorio"));
        Files.writeString(golden.resolve("relatorio/bookmark(1).html"),
                String.format(item, "Nome", "<b>a.crt</b>") + String.format(item, "contentType", "text/plain"),
                StandardCharsets.UTF_8);
        Files.writeString(rcp.resolve("relatorio/bookmark(1).html"),
                String.format(item, "Nome", "<b>b.crt</b>") + String.format(item, "contentType", "text/x"),
                StandardCharsets.UTF_8);
        // the portable case of each report: another index, not compared
        Files.createDirectories(golden.resolve("iped/index"));
        Files.createDirectories(rcp.resolve("iped/index"));
        Files.writeString(golden.resolve("iped/index/segments_1"), "1", StandardCharsets.UTF_8);
        Files.writeString(rcp.resolve("iped/index/segments_2"), "22", StandardCharsets.UTF_8);

        ExportGoldenDiff diff = new ExportGoldenDiff();
        diff.compareReports("report", golden, rcp);
        assertEquals(List.of(), diff.differences(), "other values and another case folder, same structure");
        assertEquals(new TreeSet<>(List.of("Nome", "contentType")), ExportGoldenDiff.propertyNames(rcp));

        Files.writeString(rcp.resolve("relatorio/bookmark(1).html"),
                String.format(item, "Nome", "<b>a.crt</b>") + String.format(item, "ext", "crt"),
                StandardCharsets.UTF_8);
        diff.compareReports("report", golden, rcp);
        assertEquals(List.of("report: relatorio/bookmark(1).html: 2 item properties in the Swing page, 2 in the RCP"
                + " one; first difference at property 1: Swing 'contentType' | RCP 'ext'"), diff.differences());
    }

    /**
     * Task T190: the file list of a report (the CSV of {@code ExportCSVTask},
     * written in the order the workers process the items) has the same header
     * and the same rows, in any order, its dates compared without the name of
     * the time zone ({@code BRT} or {@code GMT-03:00} for the same zone).
     */
    @Test
    void theFileListOfAReportHasTheSameRowsInAnyOrder() throws IOException {
        Path golden = Files.createDirectories(tmp.resolve("golden"));
        Path rcp = Files.createDirectories(tmp.resolve("rcp"));
        Files.writeString(golden.resolve("Lista de Arquivos.csv"), "\"Nome\";\"Tamanho\"\r\n\"a.crt\";\"1\"\r\n"
                + "\"b.crt\";\"2\"\r\n\"c.crt\";\"Tue Oct 28 21:05:09 BRT 2025\"\r\n", StandardCharsets.UTF_8);
        Files.writeString(rcp.resolve("Lista de Arquivos.csv"), "\"Nome\";\"Tamanho\"\r\n\"b.crt\";\"2\"\r\n"
                + "\"c.crt\";\"Tue Oct 28 21:05:09 GMT-03:00 2025\"\r\n\"a.crt\";\"1\"\r\n", StandardCharsets.UTF_8);
        ExportGoldenDiff diff = new ExportGoldenDiff();
        diff.compareReports("report", golden, rcp);
        assertEquals(List.of(), diff.differences(), "the same rows in another order, a zone written otherwise");
        assertTrue(!ExportGoldenDiff.withoutZones("\"Tue Oct 28 21:05:09 BRT 2025\"")
                .equals(ExportGoldenDiff.withoutZones("\"Tue Oct 28 21:05:10 BRT 2025\"")), "another time differs");

        Files.writeString(golden.resolve("Lista de Arquivos.csv"), "\"Nome\";\"Tamanho\"\r\n\"a.crt\";\"1\"\r\n"
                + "\"b.crt\";\"2\"\r\n", StandardCharsets.UTF_8);

        Files.writeString(rcp.resolve("Lista de Arquivos.csv"), "\"Nome\";\"Tamanho\"\r\n\"b.crt\";\"2\"\r\n"
                + "\"a.crt\";\"3\"\r\n", StandardCharsets.UTF_8);
        diff.compareReports("report", golden, rcp);
        assertEquals(List.of("report: Lista de Arquivos.csv: 2 rows in the Swing file, 2 in the RCP one; first"
                + " different sorted row, from character 9: Swing '\"a.crt\";\"1\"' | RCP '\"a.crt\";\"3\"'"),
                diff.differences());
    }

    /** Writes a file; {@code modified} -1 leaves the time of the write (an undated item). */
    private static void file(Path file, String content, long modified) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
        if (modified >= 0) {
            Files.setLastModifiedTime(file, FileTime.fromMillis(modified));
        }
    }

    /** A ZIP like the legacy one: a folder entry, then an entry with the NTFS dates of its item. */
    private static Path zip(Path file, long dosTimeShift, String content, long modified) throws IOException {
        try (OutputStream out = Files.newOutputStream(file);
                ZipArchiveOutputStream zip = new ZipArchiveOutputStream(out)) {
            ZipArchiveEntry folder = new ZipArchiveEntry("1/");
            folder.setTime(DATED + dosTimeShift);
            zip.putArchiveEntry(folder);
            zip.closeArchiveEntry();
            ZipArchiveEntry entry = new ZipArchiveEntry("1/a.txt");
            entry.setTime(DATED + dosTimeShift);
            X000A_NTFS ntfs = new X000A_NTFS();
            ntfs.setModifyJavaTime(new Date(modified));
            entry.addExtraField(ntfs);
            zip.putArchiveEntry(entry);
            zip.write(content.getBytes(StandardCharsets.UTF_8));
            zip.closeArchiveEntry();
        }
        return file;
    }
}
