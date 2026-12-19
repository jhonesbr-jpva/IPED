package iped.rcp.viewers.text;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.channels.ClosedByInterruptException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.search.Query;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.parser.ParseContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.engine.config.ConfigurationManager;
import iped.engine.data.IPEDSource;
import iped.engine.io.ParsingReader;
import iped.engine.task.ParsingTask;
import iped.engine.task.index.IndexTask;
import iped.parsers.standard.StandardParser;
import iped.parsers.util.MetadataUtil;

/**
 * Parse of the text of an item for the Text and Hits parts (task T129): the
 * port of the legacy {@code TextParser.parseText}
 * ({@code iped-app/.../TextParser.java:222-392}), run in the load Job of the
 * viewer that asks first for the shared {@link TextDocument} of a stamp.
 *
 * <ul>
 * <li>the item is parsed by a {@link ParsingTask} context without extracting
 * embedded items ({@code setExtractEmbedded(false)}) and a
 * {@link StandardParser} that never delegates to an external parsing process
 * ({@link #newParser()}, legacy {@code UICaseDataLoader.java:120-124}, task
 * T116), read through a {@link ParsingReader};</li>
 * <li>the text is read in blocks of {@value #BLOCK_SIZE} characters, the
 * blanks at the start of the first block trimmed as the legacy viewer did;</li>
 * <li>each block is cut into fragments and scored by the
 * {@link LuceneHitCollector} and appended to the document with its hits; the
 * document shows it at once, as the legacy viewer inserted the rows and the
 * hits of each block while the parse went on ({@code TextParser.java:257-374}):
 * a viewer that gets the document when the parse starts
 * ({@link #run(Monitor, Consumer)}) shows the text growing block by block.</li>
 * </ul>
 * Canceling keeps the text read until then (legacy: the rows already shown
 * stayed), and so does a failure of the parser. Closing the document (its
 * creator's reference, {@link TextDocument#isAbandoned()}) stops the parse at
 * its next block too.
 *
 * <p>
 * No Eclipse or toolkit type (the {@link Monitor} stands for the Job monitor):
 * the parity harness runs it in a plain JVM.
 */
public final class TextParseJob {

    private static final Logger LOGGER = LoggerFactory.getLogger(TextParseJob.class);

    /** Characters read and highlighted at a time ({@code App.TEXT_BREAK_SIZE}). */
    public static final int BLOCK_SIZE = 1_000_000;

    /** Progress and cancellation of a parse. Called from the parsing thread. */
    public interface Monitor {

        /** Whether the parse must stop (keeping the text read so far). */
        boolean isCanceled();

        /**
         * Progress of the parse: {@code done} of {@code total} (bytes of the
         * item, or characters of the text when the parser is specific to the
         * type); {@code total} is negative when unknown.
         */
        default void progress(long done, long total) {
            // no progress by default
        }

        /** Number of hits found so far. */
        default void hitsFound(int hits) {
            // nothing by default
        }
    }

    private final IItem item;
    private final IPEDSource source;
    private final Analyzer analyzer;
    private final Query query;
    private final Path directory;
    private String truncatedNotice;
    private Executor uiExecutor;

    /**
     * @param item     the item to parse
     * @param source   the case of the item (parse context; legacy
     *                 {@code App.getLastSelectedSource()})
     * @param analyzer analyzer of the case
     * @param query    query whose hits are kept, or {@code null} for none
     * @param directory folder of the temporary file, or {@code null} for the
     *                 session folder ({@code SessionTempFiles}, task T229)
     */
    public TextParseJob(IItem item, IPEDSource source, Analyzer analyzer, Query query, Path directory) {
        this.item = Objects.requireNonNull(item);
        this.source = Objects.requireNonNull(source);
        this.analyzer = Objects.requireNonNull(analyzer);
        this.query = query;
        this.directory = directory;
    }

    /**
     * Sets the line shown after a text cut because it does not fit in a
     * document ({@link TextDocument#isTruncated()}), or {@code null} for none.
     */
    public TextParseJob setTruncatedNotice(String notice) {
        this.truncatedNotice = notice;
        return this;
    }

    /**
     * Sets the executor that runs a task on the UI thread, through which the
     * document announces every block to the viewers that show it
     * ({@link TextDocument#addGrowthListener}); {@code null} (the default):
     * no announcement.
     */
    public TextParseJob setUiExecutor(Executor executor) {
        this.uiExecutor = executor;
        return this;
    }

    /**
     * The parser of the viewers: it always parses in this process, even when
     * the case enables external parsing (legacy
     * {@code UICaseDataLoader.java:120-124}, upstream #3101; task T116), so the
     * user never waits for an external parsing process to start.
     */
    public static StandardParser newParser() {
        StandardParser parser = new StandardParser();
        parser.setForkParserAllowed(false);
        return parser;
    }

    /**
     * The legacy trim of the first block ({@code TextParser.java:275-281}):
     * the blanks around all but its last character go away.
     */
    public static String trimFirstBlock(String contents) {
        int lastIndex = contents.length() - 1;
        if (lastIndex > 0) {
            return contents.substring(0, lastIndex).trim() + contents.charAt(lastIndex);
        }
        return contents;
    }

    /**
     * Parses the item into a new document. The caller owns the document
     * (closing it deletes its file).
     *
     * @throws Exception when the parse cannot start (no document)
     */
    public TextDocument run(Monitor monitor) throws Exception {
        return run(monitor, null);
    }

    /**
     * Parses the item into a new document, handed to {@code started} once the
     * parse starts (before its first block), so that a viewer shows the text as
     * it grows; returns it when the parse ended. The receiver of
     * {@code started} owns the document (closing it deletes its file once no
     * viewer shows it, and stops the parse); without {@code started}, the
     * caller owns the returned document. A failure after {@code started} keeps
     * the text read until then and ends the document as canceled.
     *
     * @param started receives the document before its first block, on this
     *                thread; {@code null} for none
     * @throws Exception when the parse cannot start (no document handed out),
     *                   or failed after it started
     */
    public TextDocument run(Monitor monitor, Consumer<TextDocument> started) throws Exception {
        StandardParser parser = newParser();
        Metadata metadata = MetadataUtil.clone(item.getMetadata());
        ParsingTask.fillMetadata(item, metadata);
        ParsingTask expander = new ParsingTask(item, parser);
        expander.init(ConfigurationManager.get());
        ParseContext context = expander.getTikaContext(source);
        expander.setExtractEmbedded(false);

        // the file of the document first: when it cannot be created, no
        // stream of the item is left open
        TextDocument.Builder builder = TextDocument.builder(directory, uiExecutor);
        TextDocument document = builder.document();
        boolean handedOut = false;
        boolean finished = false;
        boolean returned = false;
        InputStream stream = null;
        ParsingReader reader = null;
        try {
            stream = item.getTikaStream();
            CountingStream counting = null;
            long total = textSize();
            if (item.getLength() != null && !parser.hasSpecificParser(metadata)) {
                // legacy: progress by the bytes read when no specific parser
                total = item.getLength();
                counting = new CountingStream(stream);
                stream = counting;
            }
            reader = new ParsingReader(parser, stream, metadata, context);
            reader.startBackgroundParsing();
            if (started != null) {
                started.accept(document);
                handedOut = true;
            }
            Monitor parseMonitor = new Monitor() {
                @Override
                public boolean isCanceled() {
                    // nobody waits for more text once the document is closed
                    return monitor.isCanceled() || document.isAbandoned();
                }

                @Override
                public void progress(long done, long all) {
                    monitor.progress(done, all);
                }

                @Override
                public void hitsFound(int hits) {
                    monitor.hitsFound(hits);
                }
            };
            boolean canceled = parse(reader, builder, counting, total, parseMonitor);
            if (builder.isTruncated()) {
                builder.appendNotice(truncatedNotice);
            }
            builder.build(canceled);
            finished = !canceled;
            returned = true;
            return document;
        } finally {
            if (!builder.isBuilt()) {
                if (handedOut) {
                    builder.buildAfterFailure();
                } else {
                    builder.abort();
                }
            } else if (!returned && !handedOut) {
                // built, but its last block could not be written: nobody gets the document
                document.close();
            }
            close(reader, stream, finished);
        }
    }

    /**
     * Closes the reader of the parse, or the stream of the item when the
     * reader was not created. A failure to close is only logged: it neither
     * hides the failure of the parse nor loses a document already built (its
     * caller would never close it).
     *
     * @param finished whether the parse ended; otherwise its task is
     *                 interrupted
     */
    private void close(ParsingReader reader, InputStream stream, boolean finished) {
        try {
            if (reader != null) {
                if (finished) {
                    reader.close();
                } else {
                    reader.closeAndInterruptParsingTask(false);
                }
            } else if (stream != null) {
                stream.close();
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Could not close the text parse of item {}", item.getId(), e);
        }
    }

    /** @return whether the parse was canceled */
    private boolean parse(ParsingReader reader, TextDocument.Builder builder, CountingStream counting, long total,
            Monitor monitor) throws IOException {
        LuceneHitCollector collector = new LuceneHitCollector(query, analyzer);
        char[] buffer = new char[BLOCK_SIZE];
        boolean first = true;
        long chars = 0;
        int read = 0;
        try {
            while (read != -1) {
                if (monitor.isCanceled()) {
                    return true;
                }
                int offset = 0;
                while (offset != buffer.length && (read = reader.read(buffer, offset, buffer.length - offset)) != -1) {
                    offset += read;
                    chars += read;
                    monitor.progress(counting != null ? counting.count : chars, total);
                    if (monitor.isCanceled()) {
                        return true;
                    }
                }
                if (offset == 0) {
                    continue;
                }
                String contents = new String(buffer, 0, offset);
                if (first) {
                    contents = trimFirstBlock(contents);
                    first = false;
                }
                List<LuceneHitCollector.Fragment> fragments = collector.fragments(contents);
                if (monitor.isCanceled()) {
                    return true;
                }
                boolean more = builder.append(contents, fragments);
                monitor.hitsFound(builder.hitCount());
                if (!more) {
                    break;
                }
            }
        } catch (InterruptedIOException | ClosedByInterruptException e) {
            // the parse was interrupted (canceled): keep the text read so far
            LOGGER.debug("Text parse of item {} interrupted", item.getId());
            return true;
        } catch (IOException | RuntimeException e) {
            if (monitor.isCanceled()) {
                // superseded or closed meanwhile (its item or case may be gone): a cancellation
                LOGGER.debug("Abandoned text parse of item {} ended with {}", item.getId(), e.toString());
                return true;
            }
            // legacy: a failing parser leaves the text read until then
            LOGGER.warn("Text of item {} parsed only up to {} characters", item.getId(), builder.textLength(), e);
        }
        return false;
    }

    private long textSize() {
        Object size = item.getExtraAttribute(IndexTask.TEXT_SIZE);
        return size instanceof Number number ? number.longValue() : -1;
    }

    /** Counts the bytes read from the item (legacy {@code CountInputStream}). */
    private static final class CountingStream extends FilterInputStream {

        volatile long count;

        CountingStream(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) {
                count++;
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) {
                count += n;
            }
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            long skipped = super.skip(n);
            count += skipped;
            return skipped;
        }
    }
}
