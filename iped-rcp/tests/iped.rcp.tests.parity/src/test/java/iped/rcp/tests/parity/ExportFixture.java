package iped.rcp.tests.parity;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * Fixed, versioned evidence of the export timing harness (task T115, parity
 * inventory EX-06; SC-002): {@value #SMALL_FILES} small files and
 * {@value #LARGE_FILES} files of 300 MiB, generated from a fixed seed, so
 * every run of every machine exports the same names, sizes and bytes. Change
 * {@link #VERSION} with any change to the generator: measurements of
 * different versions are not comparable.
 */
final class ExportFixture {

    /** Version of the generated set (names, sizes and bytes). */
    static final int VERSION = 1;

    static final int SMALL_FILES = 1000;
    static final int LARGE_FILES = 3;
    static final long LARGE_SIZE = 300L << 20;

    private static final long SEED = 0x7115_0001L;
    private static final int SMALL_MIN = 512;
    private static final int SMALL_MAX = 64 << 10;
    private static final int BLOCK = 1 << 20;

    private ExportFixture() {
    }

    /**
     * Writes the set into {@code dir} (created) and returns the MD5 (lower-case
     * hex) of each file by name, in creation order.
     */
    static Map<String, String> create(Path dir) throws IOException {
        Files.createDirectories(dir);
        SplittableRandom random = new SplittableRandom(SEED);
        Map<String, String> md5ByName = new LinkedHashMap<>();
        for (int i = 0; i < SMALL_FILES; i++) {
            String name = String.format("small-%04d.bin", i);
            long size = SMALL_MIN + random.nextInt(SMALL_MAX - SMALL_MIN + 1);
            md5ByName.put(name, write(dir.resolve(name), size, random));
        }
        for (int i = 0; i < LARGE_FILES; i++) {
            String name = "large-" + i + ".bin";
            md5ByName.put(name, write(dir.resolve(name), LARGE_SIZE, random));
        }
        return md5ByName;
    }

    /** Total size of the set, in bytes. */
    static long totalBytes(Path dir, Map<String, String> files) throws IOException {
        long total = 0;
        for (String name : files.keySet()) {
            total += Files.size(dir.resolve(name));
        }
        return total;
    }

    private static String write(Path file, long size, SplittableRandom random) throws IOException {
        MessageDigest md5 = md5();
        byte[] block = new byte[(int) Math.min(size, BLOCK)];
        try (OutputStream out = Files.newOutputStream(file)) {
            for (long left = size; left > 0;) {
                int len = (int) Math.min(left, block.length);
                random.nextBytes(block);
                out.write(block, 0, len);
                md5.update(block, 0, len);
                left -= len;
            }
        }
        return HexFormat.of().formatHex(md5.digest());
    }

    /** A new MD5 digest. */
    static MessageDigest md5() {
        try {
            return MessageDigest.getInstance("MD5");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 is a required JDK algorithm", e);
        }
    }
}
