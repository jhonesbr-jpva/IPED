package iped.rcp.core.session;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.util.Bits;
import org.sleuthkit.datamodel.SleuthkitCase;
import org.sleuthkit.datamodel.TskCoreException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.engine.sleuthkit.SleuthkitInputStreamFactory;
import iped.engine.task.MinIOTask;
import iped.engine.task.index.IndexItem;
import iped.engine.util.Util;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.IMovedDataSourceResolver.Selection;
import iped.utils.IOUtil;
import iped.utils.SeekableInputStreamFactory;
import iped.utils.UTF8Properties;

/**
 * The data source containers of a case that are not where the case recorded
 * them, asked for and recorded while the case opens (task T125, inventory
 * CI-01, decision DS-11 (b) of the user, 2026-12-08).
 *
 * <p>
 * The legacy UI asks when it loads the first item of such a source: the
 * engine ({@code IndexItem.getItem}) creates the input stream factory of the
 * {@code dataSourceDecoder} of the item once per path in the process and, out
 * of a report case and when the factory checks its data source, calls
 * {@code IndexItem.checkIfExistsAndAsk}. That method uses the mapping of
 * {@value #MAPPING_FILE} of the case when it points to something that exists,
 * and otherwise opens the Swing {@code SelectImagePathWithDialog} and records
 * the answer there. In the RCP that dialog would be Swing in the UI JVM
 * (FR-031) and would fail once the JVM is headless (task T145). So the case
 * session checks the containers before the case is READY, with the same
 * rules, asks for each missing one through the {@link IMovedDataSourceResolver}
 * (the SWT question of the application) and records each answer in the format
 * of the legacy UI: the engine then reads the new location on the first load
 * of an item of the source and never reaches its dialog, without any change in
 * the engine (FR-028). The user approved that write in the case (DS-11 (b),
 * FR-004).
 *
 * <p>
 * A container that cannot be relocated refuses the case: the user cancelled
 * the question, there is no resolver (the headless parity harness), or the
 * mapping cannot be recorded (read-only media). The engine would otherwise
 * reach its Swing dialog on the first load of an item of the source. The
 * refusal is a {@link CaseOpenException.Reason#EVIDENCE_NOT_FOUND} that names
 * the container, as a missing Sleuthkit image since feature 005, with a
 * {@link NotRelocated} cause that tells the three apart (divergence DV-109,
 * approved by the user on 2026-12-08: the legacy UI opens the case, and the
 * items of the source have no content in that session). Read-only media are
 * found before anything is asked. A refused open records no container: the
 * answers are recorded once every missing container of the cases has one. The
 * images below, asked for before the containers, are written one by one: those
 * already relocated in an open that is refused afterwards stay relocated.
 *
 * <p>
 * The image of a Sleuthkit data source ({@link ImageQuestions}, task T209,
 * inventory CI-09, decision CI-09 (a) of the user, 2026-12-08) is not a
 * container of this kind: its decoder reads the {@code sleuth.db} of the
 * case, and the engine looks for the image when the case opens, in the
 * {@code IPEDSource} constructor, where the legacy UI asks through the same
 * Swing dialog, for a file only, and writes the new paths to the
 * {@code sleuth.db}. The RCP opens the case without that dialog, so the
 * constructor fails naming the image ({@link MissingImageException}); the
 * session then asks through the same resolver, for a file only, derives the
 * other segments of the image as the legacy UI does, writes the new paths to
 * the {@code sleuth.db} through the {@code SleuthkitCase} the engine opened
 * (the legacy write, approved by the user with option (a) of CI-09, FR-004)
 * and opens the case again. Read-only media are refused before anything is
 * asked (divergence DV-141). The near-live reloads, which only reopen the
 * source the open checked, never ask. Toolkit free (FR-031).
 */
public final class MovedDataSources {

    private static final Logger LOGGER = LoggerFactory.getLogger(MovedDataSources.class);

    /**
     * The mapping file of moved containers, relative to the module folder of a
     * case ({@code <case>/iped}); mirrors the private
     * {@code NEW_DATASOURCE_PATH_FILE} of {@code IndexItem}.
     */
    public static final String MAPPING_FILE = "data/newDataSourceLocations.txt";

    /** The legacy catalog of the texts of the question ({@code SelectImagePathWithDialog}). */
    private static final String UTILS_BUNDLE = "iped-utils-messages";

    /** The engine catalog, which labels a missing segment of an image ({@value #SEGMENT_NOT_FOUND_KEY}). */
    private static final String ENGINE_BUNDLE = "iped-engine-messages";

    /** The engine's label of a missing image segment ({@code IPEDSource.askNewImagePath}), followed by its path. */
    private static final String SEGMENT_NOT_FOUND_KEY = "IPEDSource.ImgFragNotFound";

    /** The longest extension (dot included) the legacy chooser filters on ({@code ImageFilter}). */
    private static final int MAX_EXTENSION = 5;

    /** Bound of the questions about one container whose answers do not exist (a defect of a resolver). */
    private static final int MAX_ATTEMPTS = 100;

    /**
     * A data source container a case refers to that is not there, and that no
     * mapping of the case relocates.
     *
     * @param moduleDir the module folder of the case ({@code <case>/iped}),
     *                  whose {@value MovedDataSources#MAPPING_FILE} records the
     *                  new location
     * @param path      the location the case recorded, as the engine computes
     *                  it ({@code Paths.get(factory.getDataSourceURI())}): it
     *                  may hold {@code ..} segments
     * @param key       the key of the mapping, {@code path} as text, as the
     *                  legacy UI records it
     * @param decoder   the input stream factory class of the items of the
     *                  source ({@code dataSourceDecoder})
     */
    public record Missing(File moduleDir, Path path, String key, String decoder) {

        public Missing {
            Objects.requireNonNull(moduleDir, "moduleDir");
            Objects.requireNonNull(path, "path");
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(decoder, "decoder");
        }

        /** @return the recorded location as the user reads it: absolute and normalized */
        public Path shown() {
            return path.toAbsolutePath().normalize();
        }
    }

    /**
     * Why a missing container, or a missing Sleuthkit image (task T209), was
     * not relocated: the cause of the {@link CaseOpenException} that refuses
     * the case (divergences DV-109 and DV-141).
     */
    public static final class NotRelocated extends Exception {

        private static final long serialVersionUID = 1L;

        /** The refusals. */
        public enum Why {
            /** The user cancelled the question. */
            CANCELLED,
            /**
             * No resolver was available to ask (the headless harness, a UI that
             * is going away); a missing Sleuthkit image keeps the refusal it had
             * before task T209 instead, without this cause.
             */
            NO_RESOLVER,
            /**
             * The new location cannot be recorded in the case: read-only media,
             * or a folder that refuses writes (the mapping of a container, the
             * {@code sleuth.db} of a Sleuthkit image).
             */
            NOT_RECORDABLE,
            /**
             * A segment of the Sleuthkit image chosen is not there, or the file
             * chosen for an image of several segments has no extension: the
             * segments are found by the name of the file chosen, as the legacy
             * {@code IPEDSource.askNewImagePath} finds them (task T209).
             */
            SEGMENT_MISSING
        }

        private final Why why;

        NotRelocated(Why why, Throwable cause) {
            super("Data source not relocated: " + why, cause);
            this.why = Objects.requireNonNull(why, "why");
        }

        /** @return why the container was not relocated */
        public Why why() {
            return why;
        }
    }

    /**
     * Whether {@code failure} is the refusal of a case whose open the user
     * cancelled at the question about a moved data source container or a
     * moved Sleuthkit image (task T264, inventory CI-01): a
     * {@link CaseOpenException.Reason#EVIDENCE_NOT_FOUND} whose cause is a
     * {@link NotRelocated} of reason {@link NotRelocated.Why#CANCELLED}. The
     * entries that open cases (the boot, Open Case and Recent Cases) log that
     * refusal at INFO, without the stack: an action of the user, not a
     * failure (the legacy UI logs nothing when its question is cancelled, and
     * the items of the source stay without content). Read-only media, a
     * missing segment, no resolver, a missing image that is not asked for and
     * every other failure are not.
     *
     * @param failure what the open threw, or {@code null}
     * @return true for the refusal that the user's Cancel caused
     */
    public static boolean cancelledByUser(Throwable failure) {
        return failure instanceof CaseOpenException open
                && open.getReason() == CaseOpenException.Reason.EVIDENCE_NOT_FOUND
                && open.getCause() instanceof NotRelocated moved && moved.why() == NotRelocated.Why.CANCELLED;
    }

    private MovedDataSources() {
    }

    /**
     * Checks the containers of every case of {@code source}, asks for each
     * missing one through {@code resolver} and records the answers in the
     * cases, before the session is READY (the class Javadoc says how). Runs in
     * the thread that opens the case, without the lock of the session; the
     * resolver shows its dialogs on the UI thread.
     *
     * @param source   the cases just opened, before any item of them loads
     * @param resolver the question of the application, or {@code null}: every
     *                 missing container then refuses the case
     * @throws CaseOpenException {@link CaseOpenException.Reason#EVIDENCE_NOT_FOUND}
     *                           naming a container that was not relocated,
     *                           with the {@link NotRelocated} cause
     */
    static void relocate(IPEDMultiSource source, IMovedDataSourceResolver resolver) throws CaseOpenException {
        List<Missing> missing = new ArrayList<>();
        for (IPEDSource atomic : source.getAtomicSources()) {
            try {
                missing.addAll(missing(atomic));
            } catch (IOException | RuntimeException e) {
                // the index could not be read: the open fails later, or the
                // engine meets the container when it loads an item
                LOGGER.warn("Could not check the data source containers of {}", atomic.getCaseDir(), e);
            }
        }
        relocate(missing, resolver);
    }

    /**
     * Asks for and records the new locations of {@code missing}: the read-only
     * media first (nothing is asked when a mapping could not be recorded), one
     * question per container (normalized location), also when several cases
     * of a multicase refer to it, and the answers recorded once every
     * container has one. Package-visible for the unit test.
     *
     * @param missing  the missing containers of the cases being opened
     * @param resolver the question, or {@code null}
     * @throws CaseOpenException the refusal naming the first container that
     *                           was not relocated
     */
    static void relocate(List<Missing> missing, IMovedDataSourceResolver resolver) throws CaseOpenException {
        if (missing.isEmpty()) {
            return;
        }
        for (Missing container : missing) {
            LOGGER.info("Data source container not found: {} (case {}, {})", container.shown(),
                    container.moduleDir().getParentFile(), container.decoder());
        }
        // read-only media first: no question whose answer could not be recorded
        for (Missing container : missing) {
            if (!canRecord(container.moduleDir())) {
                throw refusal(container, NotRelocated.Why.NOT_RECORDABLE, null);
            }
        }
        // one question per container, also when several cases of a multicase refer to it
        Map<Path, Path> answers = new LinkedHashMap<>();
        for (Missing container : missing) {
            Path shown = container.shown();
            if (answers.containsKey(shown)) {
                continue;
            }
            if (resolver == null) {
                throw refusal(container, NotRelocated.Why.NO_RESOLVER, null);
            }
            Path answer = ask(resolver, shown, Selection.FILE_OR_FOLDER);
            if (answer == null) {
                throw refusal(container, NotRelocated.Why.CANCELLED, null);
            }
            answers.put(shown, answer);
        }
        // every container has its new location: record them all
        for (Missing container : missing) {
            Path answer = answers.get(container.shown());
            try {
                record(container.moduleDir(), container.key(), answer);
            } catch (IOException | RuntimeException e) {
                throw refusal(container, NotRelocated.Why.NOT_RECORDABLE, e);
            }
            LOGGER.info("New location of the data source container {} recorded in {}: {}", container.shown(),
                    new File(container.moduleDir(), MAPPING_FILE), answer);
        }
    }

    /**
     * Asks for the new location of {@code shown} until the answer exists (for
     * {@link Selection#FILE}, as something that is not a folder) or the user
     * cancels: a container location that does not exist would bring the engine
     * back to its Swing dialog on the first load of an item of the source, and
     * an image path that does not exist would fail the case open again.
     *
     * @return the location chosen, absolute, or {@code null} when cancelled
     */
    private static Path ask(IMovedDataSourceResolver resolver, Path shown, Selection selection) {
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            Path answer = resolver.askNewLocation(shown, selection);
            if (answer == null) {
                return null;
            }
            Path absolute = answer.toAbsolutePath();
            if (Files.exists(absolute) && (selection != Selection.FILE || !Files.isDirectory(absolute))) {
                return absolute;
            }
            LOGGER.info("The new location chosen for {} does not exist (or is a folder where a file goes), "
                    + "asking again: {}", shown, absolute);
        }
        LOGGER.warn("No existing location chosen for {} in {} questions; the case is refused", shown, MAX_ATTEMPTS);
        return null;
    }

    private static CaseOpenException refusal(Missing container, NotRelocated.Why why, Throwable cause) {
        return new CaseOpenException(CaseOpenException.Reason.EVIDENCE_NOT_FOUND, container.shown(),
                "Data source container not found and not relocated (" + why + "): " + container.path(),
                new NotRelocated(why, cause));
    }

    /**
     * The missing containers of one case, with the rules of
     * {@code IndexItem.getItem} and {@code IndexItem.checkIfExistsAndAsk}:
     * nothing for a report case; for each distinct pair of the
     * {@code dataSourcePath} and {@code dataSourceDecoder} doc values of the
     * live documents, the path resolved against the case folder (a MinIO
     * address as it is; a Sleuthkit decoder reads the {@code sleuth.db} of the
     * case and is not checked here), the factory created by the same
     * reflection, with the class loader of the engine (which also sees the
     * factories of the engine plugins), one per resolved path as the engine
     * keeps them; a factory that checks its data source and whose location
     * does not exist, without a mapping that points to something that exists,
     * is missing.
     *
     * @param atomic a case opened, before any item of it loads in this process
     * @return the missing containers, in the order of the index
     * @throws IOException when the index cannot be read
     */
    public static List<Missing> missing(IPEDSource atomic) throws IOException {
        if (atomic.isReport()) {
            return List.of();
        }
        File moduleDir = atomic.getModuleDir();
        String caseDir = moduleDir.getParent();
        List<Missing> missing = new ArrayList<>();
        Set<String> checked = new HashSet<>();
        for (Map.Entry<String, String> pair : sourcePairs(atomic.getReader())) {
            String sourcePath = pair.getKey();
            String decoder = pair.getValue();
            if (SleuthkitInputStreamFactory.class.getName().equals(decoder)) {
                continue;
            }
            String resolved;
            try {
                resolved = MinIOTask.MinIOInputInputStreamFactory.class.getName().equals(decoder) ? sourcePath
                        : Util.getResolvedFile(caseDir, sourcePath).toString();
            } catch (RuntimeException e) {
                LOGGER.warn("Data source path of {} not checked, not a path here: {}", atomic.getCaseDir(), sourcePath);
                continue;
            }
            if (checked.add(resolved)) {
                Missing container = check(moduleDir, resolved, decoder);
                if (container != null) {
                    missing.add(container);
                }
            }
        }
        return missing;
    }

    /**
     * The distinct pairs of path and decoder of the live documents, in the
     * order of the index (doc values, sorted per segment by ordinal).
     *
     * @return the pairs, as entries {@code path -> decoder}
     */
    private static List<Map.Entry<String, String>> sourcePairs(IndexReader reader) throws IOException {
        Set<Map.Entry<String, String>> pairs = new LinkedHashSet<>();
        for (LeafReaderContext context : reader.leaves()) {
            LeafReader leaf = context.reader();
            SortedDocValues paths = leaf.getSortedDocValues(IndexItem.SOURCE_PATH);
            SortedDocValues decoders = leaf.getSortedDocValues(IndexItem.SOURCE_DECODER);
            if (paths == null || decoders == null) {
                continue;
            }
            Bits live = leaf.getLiveDocs();
            Set<Long> seen = new HashSet<>();
            for (int doc = paths.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = paths.nextDoc()) {
                if ((live != null && !live.get(doc)) || !decoders.advanceExact(doc)) {
                    continue;
                }
                int pathOrd = paths.ordValue();
                int decoderOrd = decoders.ordValue();
                if (seen.add(((long) pathOrd << 32) | (decoderOrd & 0xFFFFFFFFL))) {
                    pairs.add(Map.entry(paths.lookupOrd(pathOrd).utf8ToString(),
                            decoders.lookupOrd(decoderOrd).utf8ToString()));
                }
            }
        }
        return new ArrayList<>(pairs);
    }

    /**
     * The container of the factory {@code decoder} over {@code resolved} when
     * it is missing, else {@code null}. The factory is created and released
     * here (a ZIP or UFDR factory holds a thread pool); a decoder that is not
     * available (a plugin missing) is not checked, as the engine cannot read
     * the items of the source either.
     */
    private static Missing check(File moduleDir, String resolved, String decoder) {
        SeekableInputStreamFactory factory;
        try {
            factory = newFactory(decoder, resolved);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            LOGGER.warn("Data source {} not checked: its decoder {} could not be created ({})", resolved, decoder,
                    e.toString());
            return null;
        }
        try {
            if (!factory.checkIfDataSourceExists()) {
                return null;
            }
            Path path = Paths.get(factory.getDataSourceURI());
            if (Files.exists(path)) {
                return null;
            }
            String key = path.toString();
            Path mapped = mappedLocation(moduleDir, key);
            if (mapped != null && Files.exists(mapped)) {
                LOGGER.debug("Data source container {} relocated by the mapping of the case to {}", path, mapped);
                return null;
            }
            return new Missing(moduleDir, path, key, decoder);
        } catch (RuntimeException e) {
            LOGGER.warn("Data source {} not checked ({})", resolved, e.toString());
            return null;
        } finally {
            if (factory instanceof Closeable closeable) {
                try {
                    closeable.close();
                } catch (IOException | RuntimeException e) {
                    LOGGER.debug("Ignoring the failure to release the factory of {}", resolved, e);
                }
            }
        }
    }

    /**
     * The factory of the items of a source, created as {@code IndexItem.getItem}
     * creates it: the class named by the decoder, from the class loader of the
     * engine, with its {@code Path} constructor, else its {@code URI} one.
     */
    private static SeekableInputStreamFactory newFactory(String decoder, String resolved)
            throws ReflectiveOperationException {
        Class<?> type = Class.forName(decoder, true, IndexItem.class.getClassLoader());
        Object factory;
        try {
            Constructor<?> constructor = type.getConstructor(Path.class);
            factory = constructor.newInstance(Path.of(resolved));
        } catch (NoSuchMethodException e) {
            Constructor<?> constructor = type.getConstructor(URI.class);
            factory = constructor.newInstance(URI.create(resolved));
        }
        return (SeekableInputStreamFactory) factory;
    }

    /**
     * The location the mapping of a case gives to a container, as
     * {@code IndexItem.loadDataSourcePath} reads it: the value of {@code key}
     * in {@value #MAPPING_FILE}, resolved against the case folder. An
     * unreadable file or value counts as no mapping (the question then
     * replaces it).
     *
     * @param moduleDir the module folder of the case ({@code <case>/iped})
     * @param key       the location the case recorded, as text
     * @return the mapped location (it may not exist), or {@code null}
     */
    public static Path mappedLocation(File moduleDir, String key) {
        File file = new File(moduleDir, MAPPING_FILE);
        if (!file.exists()) {
            return null;
        }
        UTF8Properties mapping = new UTF8Properties();
        try {
            mapping.load(file);
        } catch (IOException e) {
            LOGGER.warn("Could not read the moved data source mapping {}: {}", file, e.toString());
            return null;
        }
        String value = mapping.getProperty(key);
        if (value == null) {
            return null;
        }
        try {
            return Util.getResolvedFile(moduleDir.getParentFile().toPath().toString(), value);
        } catch (RuntimeException e) {
            LOGGER.warn("Ignoring the moved data source mapping of {} in {}, not a path here: {}", key, file, value);
            return null;
        }
    }

    /**
     * Records the new location of a container as
     * {@code IndexItem.saveDataSourcePath} does: {@value #MAPPING_FILE} loaded
     * when it exists, {@code key} set to the location relative to the case
     * folder ({@code Util.getRelativePath} of the module folder; absolute on
     * another root) and the file stored again by {@code UTF8Properties}, so
     * the engine and the legacy UI read it. Unlike the legacy UI, a failure is
     * thrown, not swallowed.
     *
     * @param moduleDir the module folder of the case ({@code <case>/iped})
     * @param key       the location the case recorded, as text
     * @param location  the new location, which exists
     * @throws IOException when the mapping cannot be read or written
     */
    public static void record(File moduleDir, String key, Path location) throws IOException {
        File file = new File(moduleDir, MAPPING_FILE);
        UTF8Properties mapping = new UTF8Properties();
        if (file.exists()) {
            mapping.load(file);
        }
        mapping.setProperty(key, Util.getRelativePath(moduleDir, location.toFile()));
        mapping.store(file);
    }

    /**
     * Whether the mapping of a case can be written, with the probe the session
     * uses for the bookmarks of a case: the mapping file accepts appends, or
     * it does not exist and its folder accepts a new file (created and
     * deleted at once).
     *
     * @param moduleDir the module folder of the case ({@code <case>/iped})
     * @return false on read-only media, or when the folder refuses writes
     */
    public static boolean canRecord(File moduleDir) {
        File file = new File(moduleDir, MAPPING_FILE);
        return IOUtil.canWrite(file) || (!file.exists() && IOUtil.canCreateFile(file.getParentFile()));
    }

    /**
     * The text of the warning about a missing container: the legacy
     * {@code SelectImage.ImageNotFound} followed by the location
     * ({@code SelectImagePathWithDialog.run}), here absolute and normalized.
     */
    public static String warningText(Path missing) {
        return Messages.getString(UTILS_BUNDLE, "SelectImage.ImageNotFound") + missing.toAbsolutePath().normalize();
    }

    /**
     * The title of the file or folder chooser: the legacy
     * {@code SelectImage.NewImgPath} followed by the name of the missing
     * location, with a space between them when the catalog has none (the
     * German one).
     */
    public static String chooserTitle(Path missing) {
        String label = Messages.getString(UTILS_BUNDLE, "SelectImage.NewImgPath");
        String name = name(missing);
        boolean separated = label.isEmpty() || Character.isWhitespace(label.charAt(label.length() - 1));
        return separated ? label + name : label + ' ' + name;
    }

    /**
     * The extension the file chooser filters on, as the legacy
     * {@code ImageFilter}: the last dot of the name and what follows, when it
     * is one of the last {@value #MAX_EXTENSION} characters, in lower case; a
     * lone dot is no extension.
     *
     * @return the extension with its dot (e.g. {@code .ufdr}), or {@code null}
     */
    public static String filterExtension(Path missing) {
        String name = name(missing);
        int dot = name.lastIndexOf('.');
        if (dot == -1 || dot < name.length() - MAX_EXTENSION || dot == name.length() - 1) {
            return null;
        }
        return name.substring(dot).toLowerCase(Locale.ROOT);
    }

    private static String name(Path missing) {
        Path name = missing.toAbsolutePath().normalize().getFileName();
        return name == null ? missing.toString() : name.toString();
    }

    // ------------------------------------------------------------------
    // The image of a Sleuthkit data source (task T209)

    /**
     * The line of the refusal of a missing image segment: the engine's label
     * {@code IPEDSource.ImgFragNotFound}, in the UI language, followed by the
     * path of the segment, as the legacy {@code askNewImagePath} words its
     * failure.
     *
     * @param segment the segment that is not there, as derived
     */
    public static String segmentText(Path segment) {
        String label = Messages.getString(ENGINE_BUNDLE, SEGMENT_NOT_FOUND_KEY);
        return (label.startsWith("!") ? "" : label) + segment;
    }

    /**
     * Whether the new paths of an image can be written to the {@code sleuth.db}
     * of a case, with the probe the engine uses to decide whether it opens that
     * database in place ({@code SleuthkitInputStreamFactory.getWriteableDBPath}):
     * the database accepts appends and its folder accepts a new file (created
     * and deleted at once), which SQLite needs for its journal.
     *
     * @param database the {@code sleuth.db} of the case
     * @return false on read-only media, or when the database or its folder
     *         refuse writes
     */
    public static boolean canRecordImagePaths(Path database) {
        File file = database.toFile();
        File folder = file.getAbsoluteFile().getParentFile();
        return IOUtil.canWrite(file) && folder != null && IOUtil.canCreateFile(folder);
    }

    /**
     * The image path the user reads in the question and in the refusal: the
     * first path of the image as the case recorded it, absolute and normalized;
     * a relative one (a portable case) resolved against the case folder, where
     * the engine looks for it, rather than against the working folder of the
     * process, as the legacy dialog shows it.
     *
     * @param caseDir  the case folder
     * @param recorded the first path of the image in the {@code sleuth.db}
     */
    static Path imageShown(File caseDir, String recorded) {
        Path path = Path.of(recorded.strip());
        return (path.isAbsolute() ? path : caseDir.toPath().resolve(path)).toAbsolutePath().normalize();
    }

    /**
     * A segment of an image relocated to a file the user chose that is not
     * there, or the file chosen when it has no extension: the refusal names it.
     */
    static final class SegmentMissing extends Exception {

        private static final long serialVersionUID = 1L;

        private final String segment;

        SegmentMissing(String segment) {
            super("Image segment not found: " + segment);
            this.segment = segment;
        }

        /** @return the path of the segment, as derived */
        String segment() {
            return segment;
        }
    }

    /**
     * The paths of the segments of an image relocated to {@code chosen}, as
     * the legacy {@code IPEDSource.askNewImagePath} derives them
     * ({@code IPEDSource.java:720-736}): the absolute path chosen, for an image
     * of one path; else, in the recorded order, the path chosen up to its last
     * dot followed by the extension of each recorded path (from its last dot),
     * each of which must exist. Both use the last dot of the whole path, as the
     * legacy code does. Where the legacy code fails with a
     * {@link StringIndexOutOfBoundsException}, the file chosen without a dot
     * is a missing segment that names that file, and a recorded path without a
     * dot gives no extension.
     *
     * @param recorded the paths of the image in the {@code sleuth.db}, in order
     * @param chosen   the file the user chose, which exists
     * @return the new paths, in the recorded order
     * @throws SegmentMissing naming the first segment that is not there
     */
    static List<String> segments(List<String> recorded, Path chosen) throws SegmentMissing {
        String chosenPath = chosen.toFile().getAbsolutePath();
        if (recorded.size() == 1) {
            return List.of(chosenPath);
        }
        int dot = chosenPath.lastIndexOf('.');
        if (dot == -1) {
            throw new SegmentMissing(chosenPath);
        }
        String base = chosenPath.substring(0, dot);
        List<String> paths = new ArrayList<>();
        for (String path : recorded) {
            int extension = path.lastIndexOf('.');
            String segment = base + (extension == -1 ? "" : path.substring(extension));
            if (!new File(segment).exists()) {
                throw new SegmentMissing(segment);
            }
            paths.add(segment);
        }
        return paths;
    }

    /**
     * The image paths of the {@code sleuth.db} of a case: the
     * {@code SleuthkitCase} of the engine; a seam of the unit test.
     */
    interface ImagePaths {

        /** @return the paths of each image, by its object id, as {@code SleuthkitCase.getImagePaths} gives them */
        Map<Long, List<String>> read() throws Exception;

        /** Writes the paths of an image, as {@code SleuthkitCase.setImagePaths} does. */
        void write(long image, List<String> paths) throws Exception;
    }

    /** Gives the image paths of a {@code sleuth.db}; a seam of the unit test. */
    @FunctionalInterface
    interface ImagePathsOpener {

        /** @param database the {@code sleuth.db} of the case */
        ImagePaths open(Path database) throws Exception;
    }

    /**
     * The {@code SleuthkitCase} the engine opened for the case, from its cache
     * ({@code SleuthkitInputStreamFactory.openSleuthkitCase}, by the normalized
     * path of the database): the instance the failed {@code IPEDSource}
     * constructor used, which the next one uses again, so the paths written
     * there are the ones the engine reads when the case opens again.
     */
    static final ImagePathsOpener ENGINE_CACHE = database -> {
        SleuthkitCase sleuthCase = SleuthkitInputStreamFactory.openSleuthkitCase(database);
        return new ImagePaths() {

            @Override
            public Map<Long, List<String>> read() throws TskCoreException {
                return sleuthCase.getImagePaths();
            }

            @Override
            public void write(long image, List<String> paths) throws TskCoreException {
                sleuthCase.setImagePaths(image, paths);
            }
        };
    };

    /**
     * The questions about the moved Sleuthkit images of one case open (task
     * T209, inventory CI-09, decision CI-09 (a) of the user, 2026-12-08).
     *
     * <p>
     * The legacy UI opens a case with {@code askImagePathIfNotFound=true}: an
     * image of the {@code sleuth.db} that the engine can neither find nor
     * relocate ({@code IPEDSource.fixImagePathsToLocalEnvironment}) is asked
     * for through the Swing {@code SelectImagePathWithDialog}, for a file only
     * (the warning and a {@code JFileChooser} filtered on the extension of the
     * recorded path); the other segments are derived from the name chosen
     * ({@code askNewImagePath}) and written to the {@code sleuth.db} through
     * the {@code SleuthkitCase} ({@code updateImagePaths} →
     * {@code setImagePaths}). The RCP opens the case without that dialog, so
     * the constructor fails naming the image ({@link MissingImageException});
     * here the case session, in the thread that opens the case and without its
     * lock:
     * <ol>
     * <li>without a resolver (the headless harness), keeps the refusal of
     * before, touching nothing;</li>
     * <li>refuses read-only media first, without asking
     * ({@link #canRecordImagePaths}; divergence DV-141, a decision of the
     * task): the paths the Sleuthkit would keep only in the memory of this
     * process would not reach the {@code SleuthkitServer} processes of the
     * robust image reading, which read the {@code sleuth.db} from disk;</li>
     * <li>takes the {@code SleuthkitCase} of the engine cache
     * ({@link #ENGINE_CACHE}) and the image whose first path is the one the
     * engine named;</li>
     * <li>asks for it through the {@link IMovedDataSourceResolver}, for a file
     * only (the SWT warning with File... and Cancel, then the native file
     * chooser, divergence DV-110), once per image path in the open: a case of
     * a multicase that names the same image takes the file already chosen;
     * a file that does not exist (or a folder) is asked for again;</li>
     * <li>derives the segments as the legacy UI does ({@link #segments});</li>
     * <li>writes them to the {@code sleuth.db} (the legacy write, approved by
     * the user with option (a) of CI-09, FR-004), after which the session
     * opens the cases again; each image that is missing is asked for, one at a
     * time, until the cases open.</li>
     * </ol>
     * The refusals are {@link CaseOpenException.Reason#EVIDENCE_NOT_FOUND}:
     * without a resolver the refusal of before, the
     * {@link MissingImageException} itself; the question cancelled, read-only
     * media and a missing segment, the image (or the segment) with a
     * {@link NotRelocated} cause ({@code CANCELLED}, {@code NOT_RECORDABLE},
     * {@code SEGMENT_MISSING}). A refusal writes nothing of the image it
     * refuses; the images answered before it in the same open keep their new
     * paths, as in the legacy UI, which also writes each image before it asks
     * for the next ({@code IPEDSource.java:636-689}), so the next open does not
     * ask for them. An image still missing after its new paths were written is
     * refused, never asked again.
     */
    static final class ImageQuestions {

        private final ImagePathsOpener opener;

        /** The file chosen for each image, by the path shown in its question. */
        private final Map<Path, Path> answers = new HashMap<>();

        /** The images whose new paths were written in this open, by case folder and image id. */
        private final Set<String> relocated = new HashSet<>();

        /** The questions of an open, over the {@code SleuthkitCase} of the engine cache. */
        ImageQuestions() {
            this(ENGINE_CACHE);
        }

        /** @param opener the image paths of a {@code sleuth.db} (the unit test passes its own) */
        ImageQuestions(ImagePathsOpener opener) {
            this.opener = Objects.requireNonNull(opener, "opener");
        }

        /**
         * Asks for the image the engine could not find and writes its new
         * paths to the {@code sleuth.db} of its case; the caller then opens the
         * cases again.
         *
         * @param missing  the failure of the case open that names the image
         * @param resolver the question of the application, or {@code null}
         * @throws CaseOpenException the refusal: {@code missing} itself when
         *                           the image is not asked for, else the image
         *                           (or a missing segment) with a
         *                           {@link NotRelocated} cause
         */
        void relocate(MissingImageException missing, IMovedDataSourceResolver resolver) throws CaseOpenException {
            File caseDir = missing.caseDir();
            Path database = caseDir.toPath().resolve(IPEDSource.SLEUTH_DB);
            Path shown = imageShown(caseDir, missing.recorded());
            LOGGER.info("Sleuthkit image not found: {} (case {})", shown, caseDir);
            Path chosen = answers.get(shown);
            if (chosen == null && resolver == null) {
                // nobody to ask (the headless harness): the refusal of before
                throw missing;
            }
            // read-only media first: nothing is asked when the new paths could not be written
            if (!canRecordImagePaths(database)) {
                throw imageRefusal(missing, shown, NotRelocated.Why.NOT_RECORDABLE, missing.getCause());
            }
            ImagePaths paths;
            Map.Entry<Long, List<String>> image;
            try {
                paths = opener.open(database);
                image = find(paths.read(), missing.recorded());
            } catch (Exception e) {
                LOGGER.warn("Could not read the image paths of {}; the case is refused as before", database, e);
                throw missing;
            }
            if (image == null) {
                LOGGER.warn("No image of {} has the path the engine named ({}); the case is refused as before",
                        database, missing.recorded());
                throw missing;
            }
            if (!relocated.add(caseKey(caseDir) + '#' + image.getKey())) {
                LOGGER.warn("The Sleuthkit image {} of case {} is still not found after its new paths were written; "
                        + "the case is refused", shown, caseDir);
                throw missing;
            }
            if (chosen != null) {
                LOGGER.info("The Sleuthkit image {} of case {} takes the file already chosen in this open: {}", shown,
                        caseDir, chosen);
            } else {
                chosen = ask(resolver, shown, Selection.FILE);
                if (chosen == null) {
                    throw imageRefusal(missing, shown, NotRelocated.Why.CANCELLED, missing.getCause());
                }
                answers.put(shown, chosen);
            }
            List<String> segments;
            try {
                segments = segments(image.getValue(), chosen);
            } catch (SegmentMissing e) {
                Path segment = segmentPath(e.segment(), shown);
                throw new CaseOpenException(CaseOpenException.Reason.EVIDENCE_NOT_FOUND, segment,
                        "Sleuthkit image " + missing.recorded() + " not relocated to " + chosen + ": " + e.getMessage(),
                        new NotRelocated(NotRelocated.Why.SEGMENT_MISSING, e));
            }
            try {
                paths.write(image.getKey(), segments);
            } catch (Exception e) {
                throw imageRefusal(missing, shown, NotRelocated.Why.NOT_RECORDABLE, e);
            }
            LOGGER.info("New paths of the Sleuthkit image {} written to {}: {}", shown, database, segments);
        }

        /** The image whose first path is the one the engine named, or null. */
        private static Map.Entry<Long, List<String>> find(Map<Long, List<String>> images, String recorded) {
            Map.Entry<Long, List<String>> trimmed = null;
            for (Map.Entry<Long, List<String>> image : images.entrySet()) {
                List<String> paths = image.getValue();
                if (paths == null || paths.isEmpty() || paths.get(0) == null) {
                    continue;
                }
                if (recorded.equals(paths.get(0))) {
                    return image;
                }
                if (trimmed == null && recorded.strip().equals(paths.get(0).strip())) {
                    trimmed = image;
                }
            }
            return trimmed;
        }

        private static String caseKey(File caseDir) {
            try {
                return caseDir.getCanonicalPath();
            } catch (IOException e) {
                return caseDir.getAbsolutePath();
            }
        }

        private static Path segmentPath(String segment, Path fallback) {
            try {
                return Path.of(segment);
            } catch (InvalidPathException e) {
                return fallback;
            }
        }

        private static CaseOpenException imageRefusal(MissingImageException missing, Path shown, NotRelocated.Why why,
                Throwable cause) {
            return new CaseOpenException(CaseOpenException.Reason.EVIDENCE_NOT_FOUND, shown,
                    "Sleuthkit image not found and not relocated (" + why + "): " + missing.recorded(),
                    new NotRelocated(why, cause));
        }
    }
}
