package iped.engine.task;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.MessageDigestSpi;
import java.security.NoSuchAlgorithmException;
import java.security.Provider;
import java.security.Security;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.function.Predicate;

import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import iped.configuration.Configurable;
import iped.configuration.IConfigurationDirectory;
import iped.data.ICaseData;
import iped.data.IItem;
import iped.engine.config.AbstractTaskConfig;
import iped.engine.config.ConfigurationManager;
import iped.engine.config.EnableTaskProperty;
import iped.engine.config.HashTaskConfig;
import iped.engine.core.Statistics;
import iped.engine.data.CaseData;
import iped.engine.data.Item;
import iped.parsers.whatsapp.WhatsAppParser;
import iped.utils.UTF8Properties;

/**
 * Tests of {@link HashTask}. Besides the hash values, they check that an item whose hashing failed or was
 * interrupted leaves no partial digest behind: a worker reuses the same task instance for all its items. HashTask
 * hashes an item declared up to 1 MiB inline, on the worker thread, and a longer one in chunks, the digests of each
 * chunk being updated by jobs of a shared pool; the failure tests run on both paths (suffixes Inline and Pipelined).
 */
public class HashTaskTest {

    private static final String[] ALGORITHMS = { "md5", "sha-1", "sha-256", "edonkey" };

    /** Algorithm provided by {@link FaultyDigestProvider}; no letter i, so it upper-cases the same in any locale. */
    private static final String FAULTY_ALGORITHM = "faulty-test-hash";

    /** Data on which {@link FaultyDigestSpi} throws an exception. */
    private static final byte[] FAULT_TRIGGER = "FAULT".getBytes(StandardCharsets.US_ASCII);

    /** Data on which {@link FaultyDigestSpi} throws an error. */
    private static final byte[] ERROR_TRIGGER = "ERROR".getBytes(StandardCharsets.US_ASCII);

    private static final byte[] PARTIAL = "first chunk of an item that is not read to the end"
            .getBytes(StandardCharsets.US_ASCII);

    private static final byte[] FOX = "The quick brown fox jumps over the lazy dog".getBytes(StandardCharsets.US_ASCII);

    /** Read buffer of HashTask: an item declared up to this length is hashed inline, a longer one by pool jobs. */
    private static final int HASH_BUFFER_LEN = 1024 * 1024;

    /** Declared length of a failing item hashed inline, on the worker thread. */
    private static final long INLINE = 2 * PARTIAL.length;

    /** Declared length of a failing item hashed in chunks, by jobs of the shared pool. */
    private static final long PIPELINED = 2L * HASH_BUFFER_LEN;

    private String savedSha256Property;
    private String savedHashTaskProperty;
    private Statistics stats;

    @BeforeClass
    public static void setupSecurityProvider() {
        // MD4, used by eDonkey, comes from Bouncy Castle, which Manager registers in production
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(new BouncyCastleProvider());
        }
        Security.addProvider(new FaultyDigestProvider());
    }

    @AfterClass
    public static void removeFaultyDigestProvider() {
        Security.removeProvider(FaultyDigestProvider.NAME);
    }

    @Before
    public void setUp() {
        // HashTask.init() sets these properties
        savedSha256Property = System.getProperty(WhatsAppParser.SHA256_ENABLED_SYSPROP);
        savedHashTaskProperty = System.getProperty(WhatsAppParser.HASH_TASK_ENABLED_SYSPROP);
        stats = mock(Statistics.class);
    }

    @After
    public void tearDown() throws Exception {
        Field singletonField = ConfigurationManager.class.getDeclaredField("singleton");
        singletonField.setAccessible(true);
        singletonField.set(null, null);

        restoreProperty(WhatsAppParser.SHA256_ENABLED_SYSPROP, savedSha256Property);
        restoreProperty(WhatsAppParser.HASH_TASK_ENABLED_SYSPROP, savedHashTaskProperty);
        // never leak an interrupt status to the next test, even after a failed assertion
        Thread.interrupted();
    }

    private HashTask createHashTask(boolean enabled, String... algorithms) throws Exception {
        HashTaskConfig config = new HashTaskConfig();
        UTF8Properties props = new UTF8Properties();
        if (algorithms != null && algorithms.length > 0) {
            props.setProperty("hashes", String.join("; ", algorithms));
        }
        config.processProperties(props);

        Field enabledPropField = AbstractTaskConfig.class.getDeclaredField("enabledProp");
        enabledPropField.setAccessible(true);
        EnableTaskProperty enableProp = new EnableTaskProperty(config.getTaskEnableProperty());
        enableProp.setEnabled(enabled);
        enabledPropField.set(config, enableProp);

        IConfigurationDirectory dummyDir = new IConfigurationDirectory() {
            @Override
            public void addPath(Path path) {}
            @Override
            public List<Path> getResourceLookupFolders() { return Collections.emptyList(); }
            @Override
            public List<Path> lookUpResource(Predicate<Path> predicate) { return Collections.emptyList(); }
            @Override
            public List<Path> lookUpResource(Configurable<?> configurable) { return Collections.emptyList(); }
        };

        ConfigurationManager cm = ConfigurationManager.createInstance(dummyDir);
        cm.addObject(config);

        HashTask task = new HashTask();
        Constructor<Statistics> statsConstructor = Statistics.class.getDeclaredConstructor(ICaseData.class, java.io.File.class);
        statsConstructor.setAccessible(true);
        task.stats = statsConstructor.newInstance(new CaseData(), new java.io.File("target/test-index"));
        task.init(cm);
        return task;
    }

    private static class TestItem extends Item {
        private final byte[] content;
        private final boolean throwIoException;

        public TestItem(byte[] content) {
            this(content, false);
        }

        public TestItem(byte[] content, boolean throwIoException) {
            this.content = content;
            this.throwIoException = throwIoException;
            if (content != null) {
                setLength((long) content.length);
            }
        }

        @Override
        public BufferedInputStream getBufferedInputStream() throws IOException {
            if (throwIoException) {
                throw new IOException("Simulated test I/O failure");
            }
            if (content == null) {
                return null;
            }
            return new BufferedInputStream(new ByteArrayInputStream(content));
        }
    }

    @Test
    public void testEmptyStreamKnownVectors() throws Exception {
        HashTask task = createHashTask(true, "md5", "sha-1", "sha-256", "sha-512", "edonkey");
        TestItem item = new TestItem(new byte[0]);

        task.process(item);

        assertEquals("D41D8CD98F00B204E9800998ECF8427E", item.getExtraAttribute("md5"));
        assertEquals("DA39A3EE5E6B4B0D3255BFEF95601890AFD80709", item.getExtraAttribute("sha-1"));
        assertEquals("E3B0C44298FC1C149AFBF4C8996FB92427AE41E4649B934CA495991B7852B855", item.getExtraAttribute("sha-256"));
        assertEquals("CF83E1357EEFB8BDF1542850D66D8007D620E4050B5715DC83F4A921D36CE9CE47D0D13C5D85F2B0FF8318D2877EEC2F63B931BD47417A81A538327AF927DA3E", item.getExtraAttribute("sha-512"));
        assertEquals("31D6CFE0D16AE931B73C59D7E0C089C0", item.getExtraAttribute("edonkey"));

        // Default hash should match the first algorithm (md5)
        assertEquals("D41D8CD98F00B204E9800998ECF8427E", item.getHash());
    }

    @Test
    public void testStandardTextVector() throws Exception {
        HashTask task = createHashTask(true, "sha-256", "md5", "sha-1", "sha-512", "edonkey");
        byte[] data = "The quick brown fox jumps over the lazy dog".getBytes(StandardCharsets.UTF_8);
        TestItem item = new TestItem(data);

        task.process(item);

        assertEquals("D7A8FBB307D7809469CA9ABCB0082E4F8D5651E46D3CDB762D02D0BF37C9E592", item.getExtraAttribute("sha-256"));
        assertEquals("9E107D9D372BB6826BD81D3542A419D6", item.getExtraAttribute("md5"));
        assertEquals("2FD4E1C67A2D28FCED849EE1BB76E7391B93EB12", item.getExtraAttribute("sha-1"));
        assertEquals("07E547D9586F6A73F73FBAC0435ED76951218FB7D0C8D788A309D785436BBB642E93A252A954F23912547D1E8A3B5ED6E1BFD7097821233FA0538F3DB854FEE6", item.getExtraAttribute("sha-512"));
        assertEquals("1BEE69A46BA811185C194762ABAEAE90", item.getExtraAttribute("edonkey"));

        // Default hash should be sha-256 since it was configured first
        assertEquals("D7A8FBB307D7809469CA9ABCB0082E4F8D5651E46D3CDB762D02D0BF37C9E592", item.getHash());
    }

    @Test
    public void testMultiBufferStreaming() throws Exception {
        // HASH_BUFFER_LEN is 1 MB (1048576 bytes). Use 2.5 MB to exercise buffer swapping loop
        int size = 2 * 1024 * 1024 + 512 * 1024;
        byte[] largeData = new byte[size];
        for (int i = 0; i < size; i++) {
            largeData[i] = (byte) (i % 251);
        }

        MessageDigest md5ExpectedDigest = MessageDigest.getInstance("MD5");
        byte[] expectedMd5Bytes = md5ExpectedDigest.digest(largeData);
        String expectedMd5 = HashTask.getHashString(expectedMd5Bytes);

        MessageDigest sha256ExpectedDigest = MessageDigest.getInstance("SHA-256");
        byte[] expectedSha256Bytes = sha256ExpectedDigest.digest(largeData);
        String expectedSha256 = HashTask.getHashString(expectedSha256Bytes);

        HashTask task = createHashTask(true, "md5", "sha-256");
        TestItem item = new TestItem(largeData);

        task.process(item);

        assertEquals(expectedMd5, item.getExtraAttribute("md5"));
        assertEquals(expectedSha256, item.getExtraAttribute("sha-256"));
        assertEquals(expectedMd5, item.getHash());
    }

    @Test
    public void testEdonkeyMultiChunkRollover() throws Exception {
        // CHUNK_SIZE for edonkey is 9500 KB = 9,728,000 bytes.
        // Test with 10,000,000 bytes to force multi-chunk rollover
        int chunkSize = 9500 * 1024;
        int totalSize = 10_000_000;
        byte[] data = new byte[totalSize];
        for (int i = 0; i < totalSize; i++) {
            data[i] = (byte) (i & 0x7F);
        }

        // Independently calculate expected ED2K hash
        MessageDigest md4 = MessageDigest.getInstance("MD4");
        md4.update(data, 0, chunkSize);
        byte[] chunk1Hash = md4.digest();

        md4.update(data, chunkSize, totalSize - chunkSize);
        byte[] chunk2Hash = md4.digest();

        md4.update(chunk1Hash);
        md4.update(chunk2Hash);
        byte[] expectedEd2k = md4.digest();
        String expectedEd2kStr = HashTask.getHashString(expectedEd2k);

        HashTask task = createHashTask(true, "edonkey");
        TestItem item = new TestItem(data);

        task.process(item);

        assertEquals(expectedEd2kStr, item.getExtraAttribute("edonkey"));
        assertEquals(expectedEd2kStr, item.getHash());
    }

    @Test
    public void testGetHashStringFormatting() {
        assertEquals("", HashTask.getHashString(new byte[0]));

        byte[] zerosAndNibbles = new byte[] { 0x00, 0x05, 0x0A, 0x0F, 0x10 };
        assertEquals("00050A0F10", HashTask.getHashString(zerosAndNibbles));

        byte[] negativeBytes = new byte[] { (byte) 0xFF, (byte) 0x80, (byte) 0xFE };
        assertEquals("FF80FE", HashTask.getHashString(negativeBytes));
    }

    @Test
    public void testNullLengthItem() throws Exception {
        HashTask task = createHashTask(true, "md5");
        TestItem item = new TestItem(new byte[] { 1, 2, 3 });
        item.setLength(null);

        task.process(item);

        assertEquals("", item.getHash());
        assertNull(item.getExtraAttribute("md5"));
    }

    @Test
    public void testQueueEndItemSkipped() throws Exception {
        HashTask task = createHashTask(true, "md5");
        TestItem item = new TestItem(new byte[] { 1, 2, 3 });
        item.setQueueEnd(true);

        task.process(item);

        assertNull(item.getHash());
        assertNull(item.getExtraAttribute("md5"));
    }

    @Test
    public void testAlreadyHashedItemSkipped() throws Exception {
        HashTask task = createHashTask(true, "md5");
        TestItem item = new TestItem(new byte[] { 1, 2, 3 });
        item.setHash("PREVIOUS_HASH");

        task.process(item);

        assertEquals("PREVIOUS_HASH", item.getHash());
        assertNull(item.getExtraAttribute("md5"));
    }

    @Test
    public void testIgnoreHardlinkSkipped() throws Exception {
        HashTask task = createHashTask(true, "md5");
        TestItem item = new TestItem(new byte[] { 1, 2, 3 });
        item.setExtraAttribute(IgnoreHardLinkTask.IGNORE_HARDLINK_ATTR, true);

        task.process(item);

        assertNull(item.getHash());
        assertNull(item.getExtraAttribute("md5"));
    }

    @Test
    public void testIoErrorHandling() throws Exception {
        HashTask task = createHashTask(true, "md5");
        TestItem item = new TestItem(new byte[10], true);

        task.process(item);

        assertEquals("true", item.getExtraAttribute("ioError"));
        assertEquals(1, task.stats.getIoErrors());
        assertNull(item.getHash());
    }

    @Test
    public void testWhatsAppSystemPropertiesSet() throws Exception {
        createHashTask(true, "sha-256", "md5");

        assertEquals("true", System.getProperty(WhatsAppParser.SHA256_ENABLED_SYSPROP));
        assertEquals("true", System.getProperty(WhatsAppParser.HASH_TASK_ENABLED_SYSPROP));
    }

    // Failures and interruptions: the failed item gets no hash, and the next item hashed by the same task instance
    // gets the reference hashes. These tests use mocked items, configuration and statistics (see newTask).

    @Test
    public void ioErrorAfterFirstChunkDoesNotChangeHashesOfNextItemInline() throws Exception {
        assertIoErrorAfterFirstChunk(INLINE);
    }

    @Test
    public void ioErrorAfterFirstChunkDoesNotChangeHashesOfNextItemPipelined() throws Exception {
        assertIoErrorAfterFirstChunk(PIPELINED);
    }

    @Test
    public void ioErrorAfterFirstEdonkeyChunkDoesNotChangeHashesOfNextItemInline() throws Exception {
        // the declared length chooses the path, and an item is read to its real end: 10 MiB read inline
        assertIoErrorAfterFirstEdonkeyChunk(HASH_BUFFER_LEN);
    }

    @Test
    public void ioErrorAfterFirstEdonkeyChunkDoesNotChangeHashesOfNextItemPipelined() throws Exception {
        assertIoErrorAfterFirstEdonkeyChunk(11L * HASH_BUFFER_LEN);
    }

    @Test
    public void runtimeExceptionAfterFirstChunkDoesNotChangeHashesOfNextItemInline() throws Exception {
        assertRuntimeExceptionAfterFirstChunk(INLINE);
    }

    @Test
    public void runtimeExceptionAfterFirstChunkDoesNotChangeHashesOfNextItemPipelined() throws Exception {
        assertRuntimeExceptionAfterFirstChunk(PIPELINED);
    }

    @Test
    public void errorAfterFirstChunkIsPropagatedWithoutChangingHashesOfNextItemInline() throws Exception {
        assertErrorAfterFirstChunkIsPropagated(INLINE);
    }

    @Test
    public void errorAfterFirstChunkIsPropagatedWithoutChangingHashesOfNextItemPipelined() throws Exception {
        assertErrorAfterFirstChunkIsPropagated(PIPELINED);
    }

    @Test
    public void interruptionAfterFirstChunkLeavesNoHashAndKeepsInterruptStatusInline() throws Exception {
        assertInterruptionAfterFirstChunk(INLINE);
    }

    @Test
    public void interruptionAfterFirstChunkLeavesNoHashAndKeepsInterruptStatusPipelined() throws Exception {
        assertInterruptionAfterFirstChunk(PIPELINED);
    }

    @Test
    public void interruptionWhileReadingFirstChunkLeavesNoHashAndKeepsInterruptStatusInline() throws Exception {
        assertInterruptionWhileReadingFirstChunk(PARTIAL.length);
    }

    @Test
    public void interruptionWhileReadingFirstChunkLeavesNoHashAndKeepsInterruptStatusPipelined() throws Exception {
        assertInterruptionWhileReadingFirstChunk(PIPELINED);
    }

    @Test
    public void exceptionInDigestOfLastChunkLeavesNoHashInline() throws Exception {
        assertFailedDigestLeavesNoHash(FAULT_TRIGGER.length, FAULT_TRIGGER);
    }

    @Test
    public void exceptionInHashingJobOfLastChunkLeavesNoHashPipelined() throws Exception {
        assertFailedDigestLeavesNoHash(PIPELINED, FAULT_TRIGGER);
    }

    @Test
    public void errorInHashingJobOfLastChunkLeavesNoHashPipelined() throws Exception {
        assertFailedDigestLeavesNoHash(PIPELINED, ERROR_TRIGGER);
    }

    @Test
    public void errorInDigestOfLastChunkIsPropagatedWithoutChangingHashesOfNextItemInline() throws Exception {
        // inline, the digest is updated on the worker thread, where an Error is propagated like one of the read
        HashTask task = newTask("md5", "sha-1", "sha-256", "edonkey", FAULTY_ALGORITHM);

        MockedItem failed = new MockedItem(ERROR_TRIGGER);
        try {
            task.process(failed.item);
            fail("the error must be propagated");
        } catch (SimulatedError e) {
            // expected
        }

        assertTrue("no hash expected", failed.hashes.isEmpty());
        assertTrue("no attribute expected", failed.attributes.isEmpty());

        assertHashes(task, FOX, referenceHashesWithFaultyAlgorithm(FOX));
    }

    @Test
    public void emptyAndKnownContentsGetReferenceHashes() throws Exception {
        HashTask task = newTask(ALGORITHMS);

        MockedItem empty = new MockedItem(new byte[0]);
        task.process(empty.item);
        assertEquals(hashes("D41D8CD98F00B204E9800998ECF8427E", "DA39A3EE5E6B4B0D3255BFEF95601890AFD80709",
                "E3B0C44298FC1C149AFBF4C8996FB92427AE41E4649B934CA495991B7852B855",
                "31D6CFE0D16AE931B73C59D7E0C089C0"), empty.attributes);
        assertEquals(Collections.singletonList("D41D8CD98F00B204E9800998ECF8427E"), empty.hashes);

        MockedItem fox = new MockedItem(FOX);
        task.process(fox.item);
        assertEquals(hashes("9E107D9D372BB6826BD81D3542A419D6", "2FD4E1C67A2D28FCED849EE1BB76E7391B93EB12",
                "D7A8FBB307D7809469CA9ABCB0082E4F8D5651E46D3CDB762D02D0BF37C9E592",
                "1BEE69A46BA811185C194762ABAEAE90"), fox.attributes);
        assertEquals(Collections.singletonList("9E107D9D372BB6826BD81D3542A419D6"), fox.hashes);
    }

    @Test
    public void contentSpanningManyReadsAndTwoEdonkeyChunksGetsReferenceHashes() throws Exception {
        HashTask task = newTask(ALGORITHMS);

        // 10 reads with the 1 MiB buffer of HashTask, 2 eDonkey chunks of 9500 KiB
        byte[] content = new byte[9500 * 1024 + 12345];
        new Random(93).nextBytes(content);
        assertReferenceHashes(task, content);
        assertReferenceHashes(task, FOX);
    }

    @Test
    public void randomContentsGetReferenceHashesOnBothPaths() throws Exception {
        HashTask task = newTask(ALGORITHMS);

        // around the 1 MiB limit between the inline and the pipelined paths, and around the eDonkey chunk of
        // 9500 KiB, hashed one after the other by the same task instance
        int[] lengths = { 1, 1000, HASH_BUFFER_LEN - 1, HASH_BUFFER_LEN, HASH_BUFFER_LEN + 1, 3 * HASH_BUFFER_LEN + 7,
                9500 * 1024, 9500 * 1024 + 1, 4096 };
        Random random = new Random(212);
        for (int length : lengths) {
            byte[] content = new byte[length];
            random.nextBytes(content);
            assertReferenceHashes(task, content);
        }
    }

    private void assertIoErrorAfterFirstChunk(long declaredLength) throws Exception {
        HashTask task = newTask(ALGORITHMS);

        MockedItem broken = new MockedItem(declaredLength, chunk(PARTIAL), (b, off, len) -> {
            throw new IOException("simulated read error");
        });
        task.process(broken.item);

        assertTrue("no hash expected", broken.hashes.isEmpty());
        assertEquals(Collections.singletonMap("ioError", "true"), broken.attributes);
        verify(stats).incIoErrors();

        assertReferenceHashes(task, FOX);
    }

    private void assertIoErrorAfterFirstEdonkeyChunk(long declaredLength) throws Exception {
        HashTask task = newTask(ALGORITHMS);

        // 10 reads of 1 MiB complete the first eDonkey chunk (9500 KiB), then the 11th read fails
        byte[] mebibyte = new byte[HASH_BUFFER_LEN];
        new Random(2).nextBytes(mebibyte);
        ReadStep[] steps = new ReadStep[11];
        Arrays.fill(steps, 0, 10, chunk(mebibyte));
        steps[10] = (b, off, len) -> {
            throw new IOException("simulated read error");
        };
        MockedItem broken = new MockedItem(declaredLength, steps);
        task.process(broken.item);

        assertTrue("no hash expected", broken.hashes.isEmpty());
        assertEquals(Collections.singletonMap("ioError", "true"), broken.attributes);

        assertReferenceHashes(task, FOX);
    }

    private void assertRuntimeExceptionAfterFirstChunk(long declaredLength) throws Exception {
        HashTask task = newTask(ALGORITHMS);

        MockedItem broken = new MockedItem(declaredLength, chunk(PARTIAL), (b, off, len) -> {
            throw new IllegalStateException("simulated failure");
        });
        task.process(broken.item);

        assertTrue("no hash expected", broken.hashes.isEmpty());
        assertTrue("no attribute expected", broken.attributes.isEmpty());
        verify(stats, never()).incIoErrors();

        assertReferenceHashes(task, FOX);
    }

    private void assertErrorAfterFirstChunkIsPropagated(long declaredLength) throws Exception {
        HashTask task = newTask(ALGORITHMS);

        SimulatedError error = new SimulatedError();
        MockedItem broken = new MockedItem(declaredLength, chunk(PARTIAL), (b, off, len) -> {
            throw error;
        });
        try {
            task.process(broken.item);
            fail("the error must be propagated");
        } catch (SimulatedError e) {
            assertSame(error, e);
        }

        assertTrue("no hash expected", broken.hashes.isEmpty());
        assertTrue("no attribute expected", broken.attributes.isEmpty());

        assertReferenceHashes(task, FOX);
    }

    private void assertInterruptionAfterFirstChunk(long declaredLength) throws Exception {
        HashTask task = newTask(ALGORITHMS);

        MockedItem interrupted = new MockedItem(declaredLength, chunk(PARTIAL), (b, off, len) -> {
            Thread.currentThread().interrupt();
            return chunk(PARTIAL).read(b, off, len);
        });
        task.process(interrupted.item);

        boolean interruptStatus = Thread.currentThread().isInterrupted();
        Thread.interrupted();
        assertTrue("the interrupt status must be preserved", interruptStatus);
        assertTrue("no hash expected", interrupted.hashes.isEmpty());
        assertTrue("no attribute expected", interrupted.attributes.isEmpty());

        assertReferenceHashes(task, FOX);
    }

    private void assertInterruptionWhileReadingFirstChunk(long declaredLength) throws Exception {
        HashTask task = newTask(ALGORITHMS);

        MockedItem interrupted = new MockedItem(declaredLength, (b, off, len) -> {
            Thread.currentThread().interrupt();
            return chunk(PARTIAL).read(b, off, len);
        });
        task.process(interrupted.item);

        boolean interruptStatus = Thread.currentThread().isInterrupted();
        Thread.interrupted();
        assertTrue("the interrupt status must be preserved", interruptStatus);
        assertTrue("no hash expected", interrupted.hashes.isEmpty());
        assertTrue("no attribute expected", interrupted.attributes.isEmpty());

        assertReferenceHashes(task, FOX);
    }

    /**
     * Hashes an item whose only chunk, so the last one, makes the digest of {@link #FAULTY_ALGORITHM} fail, and
     * checks that the failure is reported as a failure of the item.
     */
    private void assertFailedDigestLeavesNoHash(long declaredLength, byte[] content) throws Exception {
        HashTask task = newTask("md5", "sha-1", "sha-256", "edonkey", FAULTY_ALGORITHM);

        MockedItem failed = new MockedItem(declaredLength, chunk(content));
        task.process(failed.item);

        assertTrue("no hash expected", failed.hashes.isEmpty());
        assertTrue("no attribute expected", failed.attributes.isEmpty());
        verify(stats, never()).incIoErrors();

        assertHashes(task, FOX, referenceHashesWithFaultyAlgorithm(FOX));
    }

    /**
     * Creates a task initialized like in production, through {@link HashTask#init(ConfigurationManager)}, with a
     * mocked configuration and the mocked statistics of the test.
     */
    private HashTask newTask(String... algorithms) throws Exception {
        HashTaskConfig config = mock(HashTaskConfig.class);
        when(config.getAlgorithms()).thenReturn(new ArrayList<>(Arrays.asList(algorithms)));
        when(config.isEnabled()).thenReturn(true);
        ConfigurationManager configurationManager = mock(ConfigurationManager.class);
        when(configurationManager.findObject(HashTaskConfig.class)).thenReturn(config);

        HashTask task = new HashTask();
        task.init(configurationManager);
        task.stats = stats;
        return task;
    }

    /**
     * Hashes a readable item with the given content and checks that it gets the reference hashes.
     */
    private static void assertReferenceHashes(HashTask task, byte[] content) throws Exception {
        assertHashes(task, content, referenceHashes(content));
    }

    /**
     * Hashes a readable item with the given content and checks its hash attributes, and its md5 as item hash.
     */
    private static void assertHashes(HashTask task, byte[] content, Map<String, String> expected) throws Exception {
        MockedItem item = new MockedItem(content);
        task.process(item.item);

        assertEquals(expected, item.attributes);
        assertEquals(Collections.singletonList(expected.get("md5")), item.hashes);
    }

    /**
     * Reference values of {@link #ALGORITHMS}, computed directly with MessageDigest.
     */
    private static Map<String, String> referenceHashes(byte[] content) throws NoSuchAlgorithmException {
        return hashes(hex(MessageDigest.getInstance("MD5").digest(content)),
                hex(MessageDigest.getInstance("SHA-1").digest(content)),
                hex(MessageDigest.getInstance("SHA-256").digest(content)), hex(edonkey(content)));
    }

    /**
     * Reference values of {@link #ALGORITHMS} and of {@link #FAULTY_ALGORITHM}, an MD5 when it does not fail.
     */
    private static Map<String, String> referenceHashesWithFaultyAlgorithm(byte[] content)
            throws NoSuchAlgorithmException {
        Map<String, String> expected = referenceHashes(content);
        expected.put(FAULTY_ALGORITHM, expected.get("md5"));
        return expected;
    }

    private static Map<String, String> hashes(String md5, String sha1, String sha256, String edonkey) {
        Map<String, String> hashes = new LinkedHashMap<>();
        hashes.put("md5", md5);
        hashes.put("sha-1", sha1);
        hashes.put("sha-256", sha256);
        hashes.put("edonkey", edonkey);
        return hashes;
    }

    /**
     * eDonkey hash: MD4 of the content when it fits in one chunk of 9500 KiB, otherwise MD4 of the MD4s of its
     * chunks (no hash of an empty last chunk when the length is a multiple of the chunk size).
     */
    private static byte[] edonkey(byte[] content) throws NoSuchAlgorithmException {
        final int chunkSize = 9500 * 1024;
        MessageDigest md4 = MessageDigest.getInstance("MD4");
        if (content.length <= chunkSize) {
            return md4.digest(content);
        }
        for (int offset = 0; offset < content.length; offset += chunkSize) {
            MessageDigest chunkMd4 = MessageDigest.getInstance("MD4");
            chunkMd4.update(content, offset, Math.min(chunkSize, content.length - offset));
            md4.update(chunkMd4.digest());
        }
        return md4.digest();
    }

    /** Uppercase hex, like {@link HashTask#getHashString(byte[])}. */
    private static String hex(byte[] bytes) {
        return HexFormat.of().withUpperCase().formatHex(bytes);
    }

    private static void restoreProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    /** Read step returning the whole chunk (HashTask reads with a 1 MiB buffer, no chunk used here is larger). */
    private static ReadStep chunk(byte[] data) {
        return (b, off, len) -> {
            System.arraycopy(data, 0, b, off, data.length);
            return data.length;
        };
    }

    /**
     * Mocked item, recording the hash and the attributes set by HashTask. HashTask chooses the inline or the
     * pipelined path by the declared length of the item.
     */
    private static class MockedItem {

        final IItem item = mock(IItem.class);
        final List<String> hashes = new ArrayList<>();
        final Map<String, Object> attributes = new LinkedHashMap<>();

        /** Readable item with the given content. */
        MockedItem(byte[] content) throws IOException {
            this(content.length, new ByteArrayInputStream(content));
        }

        /** Item whose read calls follow the given steps. */
        MockedItem(long declaredLength, ReadStep... steps) throws IOException {
            this(declaredLength, new ScriptedInputStream(steps));
        }

        private MockedItem(long declaredLength, InputStream content) throws IOException {
            when(item.isQueueEnd()).thenReturn(false);
            when(item.getHash()).thenReturn(null);
            when(item.getExtraAttribute(IgnoreHardLinkTask.IGNORE_HARDLINK_ATTR)).thenReturn(null);
            when(item.getPath()).thenReturn("test-item");
            when(item.getLength()).thenReturn(declaredLength);
            when(item.getBufferedInputStream()).thenReturn(new BufferedInputStream(content));
            doAnswer(invocation -> {
                hashes.add(invocation.getArgument(0));
                return null;
            }).when(item).setHash(anyString());
            doAnswer(invocation -> {
                attributes.put(invocation.getArgument(0), invocation.getArgument(1));
                return null;
            }).when(item).setExtraAttribute(anyString(), any());
        }
    }

    /** One read call of a {@link ScriptedInputStream}. */
    @FunctionalInterface
    private interface ReadStep {
        int read(byte[] b, int off, int len) throws IOException;
    }

    /**
     * Stream running one step per read call, then reporting the end of the stream. As it reports no available
     * bytes, the BufferedInputStream wrapping it returns the result of each step in a separate read call.
     */
    private static class ScriptedInputStream extends InputStream {

        private final Deque<ReadStep> steps;

        ScriptedInputStream(ReadStep... steps) {
            this.steps = new ArrayDeque<>(Arrays.asList(steps));
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            ReadStep step = steps.poll();
            return step != null ? step.read(b, off, len) : -1;
        }

        @Override
        public int read() throws IOException {
            throw new UnsupportedOperationException("HashTask reads in chunks");
        }
    }

    private static class SimulatedError extends Error {

        private static final long serialVersionUID = 1L;

        SimulatedError() {
            super("simulated error");
        }
    }

    /**
     * Provider of {@link #FAULTY_ALGORITHM}, so that a digest can fail with a task initialized as in production.
     */
    private static class FaultyDigestProvider extends Provider {

        private static final long serialVersionUID = 1L;

        static final String NAME = "HashTaskTestProvider";

        FaultyDigestProvider() {
            super(NAME, "1.0", "Digest failing on demand, for HashTaskTest");
            put("MessageDigest." + FAULTY_ALGORITHM.toUpperCase(Locale.ROOT), FaultyDigestSpi.class.getName());
        }
    }

    /**
     * MD5 whose update fails on data starting with {@link #FAULT_TRIGGER} or {@link #ERROR_TRIGGER}. Public, as the
     * JCA instantiates it.
     */
    public static class FaultyDigestSpi extends MessageDigestSpi {

        private final MessageDigest md5;

        public FaultyDigestSpi() throws NoSuchAlgorithmException {
            md5 = MessageDigest.getInstance("MD5");
        }

        @Override
        protected void engineUpdate(byte input) {
            engineUpdate(new byte[] { input }, 0, 1);
        }

        @Override
        protected void engineUpdate(byte[] input, int offset, int len) {
            if (startsWith(input, offset, len, FAULT_TRIGGER)) {
                throw new IllegalStateException("simulated hashing failure");
            }
            if (startsWith(input, offset, len, ERROR_TRIGGER)) {
                throw new SimulatedError();
            }
            md5.update(input, offset, len);
        }

        private static boolean startsWith(byte[] input, int offset, int len, byte[] prefix) {
            return len >= prefix.length
                    && Arrays.equals(input, offset, offset + prefix.length, prefix, 0, prefix.length);
        }

        @Override
        protected byte[] engineDigest() {
            return md5.digest();
        }

        @Override
        protected void engineReset() {
            md5.reset();
        }
    }
}
