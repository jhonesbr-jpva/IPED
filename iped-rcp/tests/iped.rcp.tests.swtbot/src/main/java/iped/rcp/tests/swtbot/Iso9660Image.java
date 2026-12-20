package iped.rcp.tests.swtbot;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A copy, for the SWTBot legs of task T209 (the moved Sleuthkit image), of the
 * ISO-9660 image writer of the parity module ({@code iped.rcp.tests.parity.Iso9660Image},
 * task T220), which this module cannot reach. Keep the two in step.
 *
 * <p>
 * A minimal ISO-9660 image writer that uses only the JDK (task T220): the
 * system area, the primary volume descriptor, the volume descriptor set
 * terminator, the type L and type M path tables, the directory records and
 * the file extents, one logical block of 2048 bytes per sector. The build has
 * no ISO-9660 writer (only readers and converters, such as
 * {@code SleuthkitReader.isISO9660}), and the IMAPI2 route of the release
 * smokes is Windows only: this one lets the harness of the sleuth.db of each
 * case run on Windows and on the Linux legs of task T154.
 *
 * <p>
 * The Sleuthkit reads the image as a file system of its own
 * ({@code TSK_FS_TYPE_ISO9660}): it finds the directories through the type L
 * path table and their files through the directory records. Names are written
 * as given, lower case and {@code -} included, as {@code genisoimage} writes
 * them with its relaxed name options (a strict level 1 name would be upper
 * case 8.3), with the {@code ;1} version suffix on files, which the Sleuthkit
 * drops. No Joliet or Rock Ridge extension: the items the processing makes of
 * the image keep these names. Dates are fixed, so the same files make the same
 * image. Directories must fit in one sector (about 40 entries).
 */
final class Iso9660Image {

    static final int SECTOR = 2048;

    private static final int FIRST_DESCRIPTOR_SECTOR = 16;
    private static final byte DIRECTORY_FLAG = 2;
    /** 2026-12-12 00:00:00 UTC, the recording date of every record. */
    private static final byte[] RECORD_DATE = { (byte) 126, 12, 12, 0, 0, 0, 0 };
    private static final String VOLUME_DATE = "2026121200000000";

    private Iso9660Image() {
    }

    /**
     * Writes an image of {@code files} to {@code target}.
     *
     * @param volumeId the volume identifier, up to 32 characters
     * @param files    the content of each file by its path in the image,
     *                 {@code /} between the folders ({@code docs/same.txt})
     * @return {@code target}
     */
    static Path write(Path target, String volumeId, Map<String, byte[]> files) throws IOException {
        Directory root = new Directory("", null);
        for (Map.Entry<String, byte[]> file : files.entrySet()) {
            String[] parts = file.getKey().split("/");
            Directory parent = root;
            for (int i = 0; i < parts.length - 1; i++) {
                parent = parent.subdirectory(parts[i]);
            }
            parent.files.put(parts[parts.length - 1], file.getValue());
        }

        // path table order: by level, then by the number of the parent, then by name
        List<Directory> directories = new ArrayList<>();
        directories.add(root);
        for (int next = 0; next < directories.size(); next++) {
            directories.addAll(directories.get(next).subdirectories.values());
        }
        for (int i = 0; i < directories.size(); i++) {
            directories.get(i).number = i + 1;
        }

        // layout: descriptors, the two path tables, one sector per directory, the files
        int pathTableSize = 0;
        for (Directory directory : directories) {
            pathTableSize += 8 + padded(identifier(directory).length);
        }
        int pathTableSectors = sectors(pathTableSize);
        int lPathTable = FIRST_DESCRIPTOR_SECTOR + 2;
        int mPathTable = lPathTable + pathTableSectors;
        int sector = mPathTable + pathTableSectors;
        for (Directory directory : directories) {
            directory.extent = sector++;
        }
        Map<byte[], Integer> fileExtents = new LinkedHashMap<>();
        for (Directory directory : directories) {
            for (byte[] content : directory.files.values()) {
                fileExtents.put(content, sector);
                sector += Math.max(1, sectors(content.length));
            }
        }
        int totalSectors = sector;

        ByteBuffer image = ByteBuffer.allocate(totalSectors * SECTOR);
        writePrimaryDescriptor(image, volumeId, totalSectors, pathTableSize, lPathTable, mPathTable, root);
        writeTerminator(image);
        writePathTable(image, lPathTable, directories, ByteOrder.LITTLE_ENDIAN);
        writePathTable(image, mPathTable, directories, ByteOrder.BIG_ENDIAN);
        for (Directory directory : directories) {
            writeDirectory(image, directory, fileExtents);
        }
        for (Map.Entry<byte[], Integer> file : fileExtents.entrySet()) {
            image.put(file.getValue() * SECTOR, file.getKey());
        }
        Files.write(target, image.array());
        return target;
    }

    private static void writePrimaryDescriptor(ByteBuffer image, String volumeId, int totalSectors,
            int pathTableSize, int lPathTable, int mPathTable, Directory root) {
        int base = FIRST_DESCRIPTOR_SECTOR * SECTOR;
        writeDescriptorHeader(image, base, 1);
        putText(image, base + 8, 32, "");
        putText(image, base + 40, 32, volumeId.toUpperCase(java.util.Locale.ROOT));
        putBothEndian32(image, base + 80, totalSectors);
        putBothEndian16(image, base + 120, 1); // volume set size
        putBothEndian16(image, base + 124, 1); // volume sequence number
        putBothEndian16(image, base + 128, SECTOR);
        putBothEndian32(image, base + 132, pathTableSize);
        image.order(ByteOrder.LITTLE_ENDIAN).putInt(base + 140, lPathTable);
        image.order(ByteOrder.BIG_ENDIAN).putInt(base + 148, mPathTable);
        putRecord(image, base + 156, root.extent, SECTOR, true, new byte[] { 0 });
        putText(image, base + 190, 128, ""); // volume set
        putText(image, base + 318, 128, ""); // publisher
        putText(image, base + 446, 128, ""); // data preparer
        putText(image, base + 574, 128, "IPED RCP TEST HARNESS"); // application
        putText(image, base + 702, 37, ""); // copyright file
        putText(image, base + 739, 37, ""); // abstract file
        putText(image, base + 776, 37, ""); // bibliographic file
        putVolumeDate(image, base + 813, VOLUME_DATE); // creation
        putVolumeDate(image, base + 830, VOLUME_DATE); // modification
        putVolumeDate(image, base + 847, "0000000000000000"); // expiration: none
        putVolumeDate(image, base + 864, VOLUME_DATE); // effective
        image.put(base + 881, (byte) 1); // file structure version
    }

    private static void writeTerminator(ByteBuffer image) {
        writeDescriptorHeader(image, (FIRST_DESCRIPTOR_SECTOR + 1) * SECTOR, 255);
    }

    private static void writeDescriptorHeader(ByteBuffer image, int base, int type) {
        image.put(base, (byte) type);
        image.put(base + 1, "CD001".getBytes(StandardCharsets.US_ASCII));
        image.put(base + 6, (byte) 1);
    }

    private static void writePathTable(ByteBuffer image, int sector, List<Directory> directories, ByteOrder order) {
        int offset = sector * SECTOR;
        image.order(order);
        for (Directory directory : directories) {
            byte[] identifier = identifier(directory);
            image.put(offset, (byte) identifier.length);
            image.putInt(offset + 2, directory.extent);
            image.putShort(offset + 6, (short) (directory.parent == null ? 1 : directory.parent.number));
            image.put(offset + 8, identifier);
            offset += 8 + padded(identifier.length);
        }
    }

    private static void writeDirectory(ByteBuffer image, Directory directory, Map<byte[], Integer> fileExtents) {
        int start = directory.extent * SECTOR;
        int offset = start;
        offset += putRecord(image, offset, directory.extent, SECTOR, true, new byte[] { 0 });
        Directory parent = directory.parent == null ? directory : directory.parent;
        offset += putRecord(image, offset, parent.extent, SECTOR, true, new byte[] { 1 });
        // the entries of a directory are sorted by identifier
        TreeMap<String, Object> entries = new TreeMap<>(Comparator.naturalOrder());
        directory.subdirectories.forEach(entries::put);
        directory.files.forEach((name, content) -> entries.put(name + ";1", content));
        for (Map.Entry<String, Object> entry : entries.entrySet()) {
            byte[] name = entry.getKey().getBytes(StandardCharsets.US_ASCII);
            if (entry.getValue() instanceof Directory sub) {
                offset += putRecord(image, offset, sub.extent, SECTOR, true, name);
            } else {
                byte[] content = (byte[]) entry.getValue();
                offset += putRecord(image, offset, fileExtents.get(content), content.length, false, name);
            }
            if (offset - start > SECTOR) {
                throw new IllegalArgumentException("directory '" + directory.name + "' does not fit in one sector");
            }
        }
    }

    /** One directory record; @return its length. */
    private static int putRecord(ByteBuffer image, int offset, int extent, int length, boolean directory,
            byte[] identifier) {
        int recordLength = 33 + identifier.length + (identifier.length % 2 == 0 ? 1 : 0);
        image.put(offset, (byte) recordLength);
        putBothEndian32(image, offset + 2, extent);
        putBothEndian32(image, offset + 10, length);
        image.put(offset + 18, RECORD_DATE);
        image.put(offset + 25, directory ? DIRECTORY_FLAG : 0);
        putBothEndian16(image, offset + 28, 1); // volume sequence number
        image.put(offset + 32, (byte) identifier.length);
        image.put(offset + 33, identifier);
        return recordLength;
    }

    private static byte[] identifier(Directory directory) {
        return directory.parent == null ? new byte[] { 0 } : directory.name.getBytes(StandardCharsets.US_ASCII);
    }

    private static void putText(ByteBuffer image, int offset, int length, String text) {
        byte[] field = new byte[length];
        Arrays.fill(field, (byte) ' ');
        byte[] bytes = text.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(bytes, 0, field, 0, Math.min(bytes.length, length));
        image.put(offset, field);
    }

    private static void putVolumeDate(ByteBuffer image, int offset, String digits) {
        image.put(offset, digits.getBytes(StandardCharsets.US_ASCII));
        image.put(offset + 16, (byte) 0); // UTC
    }

    private static void putBothEndian16(ByteBuffer image, int offset, int value) {
        image.order(ByteOrder.LITTLE_ENDIAN).putShort(offset, (short) value);
        image.order(ByteOrder.BIG_ENDIAN).putShort(offset + 2, (short) value);
    }

    private static void putBothEndian32(ByteBuffer image, int offset, int value) {
        image.order(ByteOrder.LITTLE_ENDIAN).putInt(offset, value);
        image.order(ByteOrder.BIG_ENDIAN).putInt(offset + 4, value);
    }

    private static int padded(int length) {
        return length + (length % 2);
    }

    private static int sectors(int bytes) {
        return (bytes + SECTOR - 1) / SECTOR;
    }

    /** A directory of the image while it is laid out. */
    private static final class Directory {

        final String name;
        final Directory parent;
        final Map<String, Directory> subdirectories = new TreeMap<>();
        final Map<String, byte[]> files = new TreeMap<>();
        int number;
        int extent;

        Directory(String name, Directory parent) {
            this.name = name;
            this.parent = parent;
        }

        Directory subdirectory(String child) {
            return subdirectories.computeIfAbsent(child, n -> new Directory(n, this));
        }
    }
}
