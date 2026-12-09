package iped.rcp.tests.parity;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.apache.commons.compress.archivers.zip.X000A_NTFS;
import org.apache.commons.compress.archivers.zip.X5455_ExtendedTimestamp;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;

/**
 * Compares the outputs of the RCP exports of task T152 with the outputs the
 * Swing UI wrote for the same fixed set: the golden, captured by hand with
 * the roteiro {@code specs/004-rcp-gui-migration/export-golden-roteiro.md}
 * (parity inventory EX-01, EX-02, EX-03 and EX-07..EX-10). Collects the
 * differences, at most {@value #MAX_PER_LEG} per leg plus their count, as
 * lines for the assertion message.
 *
 * <ul>
 * <li>Folders: the same relative paths (folders and files) and the same file
 * bytes. A file dated from its item has the date of the item in both; a file
 * whose item has no date keeps the time it was written, in either export, so
 * it is told apart by a modification time within {@value #COPY_TIME_SLACK_MS}
 * ms of the creation time of the file, and only that both are undated is
 * compared. The golden must stay where the Swing UI wrote it, or be moved on
 * the same volume: a copy gets new creation times. Folder times are not
 * compared: writing a file into a folder changes its time.</li>
 * <li>ZIP files: the same entries in the same order, with the same name, kind,
 * size, CRC and dates of the extended timestamp and NTFS extra fields. The DOS
 * time of an entry is the local time of the machine (and the time of the
 * export for an undated folder entry), so it is not compared, nor is the MD5
 * of the whole file, which depends on it.</li>
 * <li>Text files (CSV, indexed words): byte for byte, the first different
 * line reported.</li>
 * <li>HTML reports (EX-03, IB-03), equivalent in structure: the same relative
 * file paths; in each page, the same links and sources ({@code href},
 * {@code src}) in the same order, the same number of table rows and, since
 * task T190, the same names of the properties of the items (the
 * {@code bkmkColLeft} cells of the item template of the report generation:
 * the properties the report shows, the chosen ones), in the same order; the
 * CSV file list of the report ({@code ExportCSVTask}, whose rows the
 * processing workers write in the order they process the items) with the same
 * header and the same rows in any order, its dates ({@code Date.toString()})
 * without the name of the time zone, which a processing writes for the same
 * zone as an abbreviation in some rows and as a GMT offset in others
 * ({@code BRT} and {@code GMT-03:00}, varying from one generation of the
 * same items to the next); any other file byte for byte. The
 * texts of a page (the date of the report, the case information, the values
 * of the properties) are not compared, nor is the case folder
 * {@value #REPORT_CASE_FOLDER} of the report output (the portable case of the
 * report: its index, the copy of the application and the logs).</li>
 * </ul>
 */
final class ExportGoldenDiff {

    /** Differences listed per leg; the rest are counted. */
    static final int MAX_PER_LEG = 20;

    /** Largest gap between the creation and the modification time of a file written without a date. */
    static final long COPY_TIME_SLACK_MS = 60_000;

    private static final Pattern LINK = Pattern.compile("(?i)\\b(?:href|src)\\s*=\\s*[\"']([^\"']*)[\"']");
    private static final Pattern ROW = Pattern.compile("(?i)<tr[\\s>]");

    /**
     * A date of the CSV file list of a report ({@code Date.toString()},
     * {@code EEE MMM dd HH:mm:ss zzz yyyy}): the date and the year in groups,
     * the name of the time zone between them.
     */
    private static final Pattern CSV_DATE = Pattern
            .compile("([A-Z][a-z]{2} [A-Z][a-z]{2} \\d{2} \\d{2}:\\d{2}:\\d{2}) [^ \"]+ (\\d{4})");

    /** The case folder of a report output, not compared: the portable case of the report. */
    static final String REPORT_CASE_FOLDER = "iped";

    /**
     * The name cell of a property of an item in a report page (the
     * {@code templates/item.html} of the report generation,
     * {@code HTMLReportTask.fillItemProperty}).
     */
    private static final Pattern PROPERTY = Pattern
            .compile("(?is)<span\\s+class=\"bkmkColLeft[^\"]*\"[^>]*>(.*?)</span>");

    private final List<String> differences = new ArrayList<>();

    /** The differences found so far, one per line. */
    List<String> differences() {
        return Collections.unmodifiableList(differences);
    }

    /** Folder export of {@code leg}: paths, bytes and file dates. */
    void compareFolders(String leg, Path golden, Path rcp) throws IOException {
        Leg out = new Leg(leg);
        if (!present(out, golden, rcp)) {
            out.end();
            return;
        }
        TreeMap<String, Entry> expected = tree(golden);
        TreeMap<String, Entry> actual = tree(rcp);
        for (String path : expected.keySet()) {
            if (!actual.containsKey(path)) {
                out.add("missing in the RCP export: " + path);
            }
        }
        for (String path : actual.keySet()) {
            if (!expected.containsKey(path)) {
                out.add("not in the Swing export: " + path);
            }
        }
        for (var entry : expected.entrySet()) {
            Entry other = actual.get(entry.getKey());
            if (other == null) {
                continue;
            }
            Entry mine = entry.getValue();
            String path = entry.getKey();
            if (mine.dir() != other.dir()) {
                out.add(path + ": a " + (mine.dir() ? "folder" : "file") + " in the Swing export, a "
                        + (other.dir() ? "folder" : "file") + " in the RCP export");
                continue;
            }
            if (mine.dir()) {
                continue;
            }
            if (mine.size() != other.size()) {
                out.add(path + ": " + mine.size() + " bytes in the Swing export, " + other.size() + " in the RCP one");
            } else if (!md5(golden.resolve(path)).equals(md5(rcp.resolve(path)))) {
                out.add(path + ": other bytes (MD5) in the RCP export");
            }
            if (mine.undated() != other.undated()) {
                out.add(path + ": " + (mine.undated() ? "undated" : "dated " + mine.modified())
                        + " in the Swing export, " + (other.undated() ? "undated" : "dated " + other.modified())
                        + " in the RCP one");
            } else if (!mine.undated() && mine.modified() != other.modified()) {
                out.add(path + ": modified " + mine.modified() + " in the Swing export, " + other.modified()
                        + " in the RCP one");
            }
        }
        out.end();
    }

    /** ZIP export of {@code leg}: entries, in order, with name, kind, size, CRC and extra field dates. */
    void compareZips(String leg, Path golden, Path rcp) throws IOException {
        Leg out = new Leg(leg);
        if (!present(out, golden, rcp)) {
            out.end();
            return;
        }
        List<String> expected = zipEntries(golden);
        List<String> actual = zipEntries(rcp);
        if (expected.size() != actual.size()) {
            out.add(expected.size() + " entries in the Swing ZIP, " + actual.size() + " in the RCP one");
        }
        for (int i = 0; i < Math.min(expected.size(), actual.size()); i++) {
            if (!expected.get(i).equals(actual.get(i))) {
                out.add("entry " + i + ": Swing " + expected.get(i) + ", RCP " + actual.get(i));
            }
        }
        for (int i = actual.size(); i < expected.size(); i++) {
            out.add("missing in the RCP ZIP: " + expected.get(i));
        }
        for (int i = expected.size(); i < actual.size(); i++) {
            out.add("not in the Swing ZIP: " + actual.get(i));
        }
        out.end();
    }

    /** Text export of {@code leg}, byte for byte, with the first different line. */
    void compareBytes(String leg, Path golden, Path rcp) throws IOException {
        Leg out = new Leg(leg);
        if (!present(out, golden, rcp)) {
            out.end();
            return;
        }
        if (Files.size(golden) == Files.size(rcp) && md5(golden).equals(md5(rcp))) {
            out.end();
            return;
        }
        try (BufferedReader expected = Files.newBufferedReader(golden, StandardCharsets.UTF_8);
                BufferedReader actual = Files.newBufferedReader(rcp, StandardCharsets.UTF_8)) {
            int line = 1;
            while (true) {
                String mine = expected.readLine();
                String other = actual.readLine();
                if (mine == null && other == null) {
                    // same lines: the line breaks or the BOM differ
                    out.add("same lines, other bytes (line breaks or BOM): " + Files.size(golden) + " bytes in"
                            + " the Swing file, " + Files.size(rcp) + " in the RCP one");
                    break;
                }
                if (!Objects.equals(mine, other)) {
                    out.add("line " + line + ": Swing " + clip(mine) + " | RCP " + clip(other));
                    break;
                }
                line++;
            }
        }
        out.end();
    }

    /** HTML report of {@code leg}, in structure: files, links and sources of each page, table rows. */
    void compareReports(String leg, Path golden, Path rcp) throws IOException {
        Leg out = new Leg(leg);
        if (!present(out, golden, rcp)) {
            out.end();
            return;
        }
        TreeMap<String, Entry> expected = reportTree(golden);
        TreeMap<String, Entry> actual = reportTree(rcp);
        for (var entry : expected.entrySet()) {
            String path = entry.getKey();
            Entry other = actual.get(path);
            if (other == null) {
                out.add("missing in the RCP report: " + path);
                continue;
            }
            if (entry.getValue().dir() || other.dir()) {
                if (entry.getValue().dir() != other.dir()) {
                    out.add(path + ": a folder in only one of the reports");
                }
                continue;
            }
            if (isPage(path)) {
                comparePage(out, path, golden.resolve(path), rcp.resolve(path));
            } else if (isCsv(path)) {
                compareRows(out, path, golden.resolve(path), rcp.resolve(path));
            } else if (entry.getValue().size() != other.size() || !md5(golden.resolve(path)).equals(md5(rcp.resolve(path)))) {
                out.add(path + ": other bytes in the RCP report");
            }
        }
        for (String path : actual.keySet()) {
            if (!expected.containsKey(path)) {
                out.add("not in the Swing report: " + path);
            }
        }
        out.end();
    }

    private static void comparePage(Leg out, String path, Path golden, Path rcp) throws IOException {
        String mine = page(golden);
        String other = page(rcp);
        List<String> expectedLinks = links(mine);
        List<String> actualLinks = links(other);
        if (!expectedLinks.equals(actualLinks)) {
            int i = 0;
            while (i < Math.min(expectedLinks.size(), actualLinks.size())
                    && expectedLinks.get(i).equals(actualLinks.get(i))) {
                i++;
            }
            out.add(path + ": " + expectedLinks.size() + " links in the Swing page, " + actualLinks.size()
                    + " in the RCP one; first difference at link " + i + ": Swing "
                    + (i < expectedLinks.size() ? clip(expectedLinks.get(i)) : "none") + " | RCP "
                    + (i < actualLinks.size() ? clip(actualLinks.get(i)) : "none"));
        }
        long expectedRows = ROW.matcher(mine).results().count();
        long actualRows = ROW.matcher(other).results().count();
        if (expectedRows != actualRows) {
            out.add(path + ": " + expectedRows + " table rows in the Swing page, " + actualRows + " in the RCP one");
        }
        List<String> expectedProperties = properties(mine);
        List<String> actualProperties = properties(other);
        if (!expectedProperties.equals(actualProperties)) {
            int i = 0;
            while (i < Math.min(expectedProperties.size(), actualProperties.size())
                    && expectedProperties.get(i).equals(actualProperties.get(i))) {
                i++;
            }
            out.add(path + ": " + expectedProperties.size() + " item properties in the Swing page, "
                    + actualProperties.size() + " in the RCP one; first difference at property " + i + ": Swing "
                    + (i < expectedProperties.size() ? clip(expectedProperties.get(i)) : "none") + " | RCP "
                    + (i < actualProperties.size() ? clip(actualProperties.get(i)) : "none"));
        }
    }

    /**
     * The text of a report page, as UTF-8 with the malformed bytes replaced:
     * the report generation writes its pages in UTF-8, but copies some pages
     * of its templates as they are (the help page {@code ajuda.htm} of the
     * pt-BR templates is ISO-8859-1), and the structure is in ASCII markup.
     */
    private static String page(Path file) throws IOException {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }

    /**
     * A CSV file of a report: the same first line (the header) and the same
     * other lines in any order, the first different one reported.
     */
    private static void compareRows(Leg out, String path, Path golden, Path rcp) throws IOException {
        List<String> mine = new ArrayList<>(page(golden).lines().map(ExportGoldenDiff::withoutZones).toList());
        List<String> other = new ArrayList<>(page(rcp).lines().map(ExportGoldenDiff::withoutZones).toList());
        String mineHeader = mine.isEmpty() ? null : mine.remove(0);
        String otherHeader = other.isEmpty() ? null : other.remove(0);
        if (!Objects.equals(mineHeader, otherHeader)) {
            out.add(path + ": header Swing " + clip(mineHeader) + " | RCP " + clip(otherHeader));
            return;
        }
        Collections.sort(mine);
        Collections.sort(other);
        if (mine.equals(other)) {
            return;
        }
        int i = 0;
        while (i < Math.min(mine.size(), other.size()) && mine.get(i).equals(other.get(i))) {
            i++;
        }
        if (i < mine.size() && i < other.size()) {
            String a = mine.get(i);
            String c = other.get(i);
            int at = 0;
            while (at < Math.min(a.length(), c.length()) && a.charAt(at) == c.charAt(at)) {
                at++;
            }
            out.add(path + ": " + mine.size() + " rows in the Swing file, " + other.size()
                    + " in the RCP one; first different sorted row, from character " + at + ": Swing "
                    + clip(around(a, at)) + " | RCP " + clip(around(c, at)));
        } else {
            out.add(path + ": " + mine.size() + " rows in the Swing file, " + other.size()
                    + " in the RCP one; first different sorted row: Swing "
                    + (i < mine.size() ? clip(mine.get(i)) : "none") + " | RCP "
                    + (i < other.size() ? clip(other.get(i)) : "none"));
        }
    }

    /** The text of {@code row} from a little before {@code at}: where two rows start to differ. */
    private static String around(String row, int at) {
        int start = Math.max(0, at - 40);
        return (start > 0 ? "..." : "") + row.substring(start);
    }

    /** A row of a CSV file list with the names of the time zones of its dates taken out. */
    static String withoutZones(String row) {
        return CSV_DATE.matcher(row).replaceAll("$1 <zone> $2");
    }

    private static boolean isCsv(String path) {
        return path.toLowerCase(java.util.Locale.ROOT).endsWith(".csv");
    }

    /** The names of the properties of the items of a report page, in order. */
    static List<String> properties(String page) {
        List<String> names = new ArrayList<>();
        Matcher matcher = PROPERTY.matcher(page);
        while (matcher.find()) {
            names.add(matcher.group(1).trim());
        }
        return names;
    }

    /**
     * The names of the properties the pages of a report output show (task
     * T190): every item property name of every page, outside the case folder
     * {@value #REPORT_CASE_FOLDER}.
     */
    static TreeSet<String> propertyNames(Path report) throws IOException {
        TreeSet<String> names = new TreeSet<>();
        for (var entry : reportTree(report).entrySet()) {
            if (!entry.getValue().dir() && isPage(entry.getKey())) {
                names.addAll(properties(page(report.resolve(entry.getKey()))));
            }
        }
        return names;
    }

    private static boolean isPage(String path) {
        String lower = path.toLowerCase(java.util.Locale.ROOT);
        return lower.endsWith(".htm") || lower.endsWith(".html");
    }

    private static List<String> links(String page) {
        List<String> links = new ArrayList<>();
        Matcher matcher = LINK.matcher(page);
        while (matcher.find()) {
            links.add(matcher.group(1));
        }
        return links;
    }

    private static boolean present(Leg out, Path golden, Path rcp) {
        boolean ok = true;
        if (!Files.exists(golden)) {
            out.add("the Swing golden has no " + golden.getFileName());
            ok = false;
        }
        if (!Files.exists(rcp)) {
            out.add("the RCP export wrote no " + rcp.getFileName());
            ok = false;
        }
        return ok;
    }

    /** A file or folder under the root of an export. */
    private record Entry(boolean dir, long size, long modified, boolean undated) {
    }

    /** The files and folders of a report output, without its case folder {@value #REPORT_CASE_FOLDER}. */
    private static TreeMap<String, Entry> reportTree(Path root) throws IOException {
        TreeMap<String, Entry> entries = tree(root);
        entries.keySet().removeIf(path -> path.equals(REPORT_CASE_FOLDER + "/")
                || path.startsWith(REPORT_CASE_FOLDER + "/"));
        return entries;
    }

    private static TreeMap<String, Entry> tree(Path root) throws IOException {
        TreeMap<String, Entry> entries = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : (Iterable<Path>) walk::iterator) {
                if (path.equals(root)) {
                    continue;
                }
                BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
                String relative = root.relativize(path).toString().replace('\\', '/');
                long modified = attributes.lastModifiedTime().toMillis();
                long created = attributes.creationTime().toMillis();
                entries.put(attributes.isDirectory() ? relative + "/" : relative,
                        new Entry(attributes.isDirectory(), attributes.size(), modified,
                                Math.abs(modified - created) <= COPY_TIME_SLACK_MS));
            }
        }
        return entries;
    }

    /** The entries of a ZIP, in the order of the file, each as a line. */
    @SuppressWarnings("deprecation") // the constructor every commons-compress version of the class path has
    private static List<String> zipEntries(Path zip) throws IOException {
        List<String> entries = new ArrayList<>();
        try (ZipFile file = new ZipFile(zip.toFile())) {
            for (ZipArchiveEntry entry : Collections.list(file.getEntriesInPhysicalOrder())) {
                StringBuilder line = new StringBuilder(entry.getName());
                line.append(entry.isDirectory() ? " folder" : " size=" + entry.getSize() + " crc=" + entry.getCrc());
                X5455_ExtendedTimestamp extended = (X5455_ExtendedTimestamp) entry
                        .getExtraField(X5455_ExtendedTimestamp.HEADER_ID);
                if (extended != null) {
                    line.append(" x5455[flags=").append(extended.getFlags()).append(" m=")
                            .append(time(extended.getModifyJavaTime())).append(" a=")
                            .append(time(extended.getAccessJavaTime())).append(" c=")
                            .append(time(extended.getCreateJavaTime())).append(']');
                }
                X000A_NTFS ntfs = (X000A_NTFS) entry.getExtraField(X000A_NTFS.HEADER_ID);
                if (ntfs != null) {
                    line.append(" ntfs[m=").append(time(ntfs.getModifyJavaTime())).append(" a=")
                            .append(time(ntfs.getAccessJavaTime())).append(" c=")
                            .append(time(ntfs.getCreateJavaTime())).append(']');
                }
                entries.add(line.toString());
            }
        }
        return entries;
    }

    private static String time(java.util.Date date) {
        return date == null ? "-" : String.valueOf(date.getTime());
    }

    static String md5(Path file) throws IOException {
        MessageDigest md5;
        try {
            md5 = MessageDigest.getInstance("MD5");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        byte[] buffer = new byte[1 << 20];
        try (InputStream in = Files.newInputStream(file)) {
            for (int read; (read = in.read(buffer)) >= 0;) {
                md5.update(buffer, 0, read);
            }
        }
        return HexFormat.of().withUpperCase().formatHex(md5.digest());
    }

    private static String clip(String text) {
        if (text == null) {
            return "(end of file)";
        }
        return text.length() <= 200 ? "'" + text + "'" : "'" + text.substring(0, 200) + "...'";
    }

    /** The differences of one leg, listed up to {@link #MAX_PER_LEG}. */
    private final class Leg {

        private final String name;
        private final TreeSet<String> lines = new TreeSet<>();
        private final List<String> ordered = new ArrayList<>();
        private int count;

        Leg(String name) {
            this.name = name;
        }

        void add(String difference) {
            count++;
            if (ordered.size() < MAX_PER_LEG && lines.add(difference)) {
                ordered.add(difference);
            }
        }

        void end() {
            for (String line : ordered) {
                differences.add(name + ": " + line);
            }
            if (count > ordered.size()) {
                differences.add(name + ": ... " + (count - ordered.size()) + " more differences");
            }
        }
    }
}
