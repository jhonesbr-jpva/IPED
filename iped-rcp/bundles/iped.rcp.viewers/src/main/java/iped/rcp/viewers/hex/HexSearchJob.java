package iped.rcp.viewers.hex;

import java.io.IOException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.ProgressBar;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.io.IStreamSource;
import iped.io.SeekableInputStream;
import iped.utils.IOUtil;

/**
 * Search of the hex viewer (task T130, inventory VW-02): the KMP search over a
 * sliding buffer of the legacy {@code HexSearcherImpl}
 * ({@code HexSearcherImpl.java:96-262}), kept in {@link Algorithm} unchanged
 * so that the positions found are the legacy ones, run in a Job with the
 * legacy non-modal progress: shown after 500 ms, with the number of hits and
 * the time left ({@code HexSearcherImpl.timeLeft}) and a cancel button that
 * keeps the matches found so far ({@code ProgressDialog},
 * {@code HexSearcherImpl.java:136-190}).
 *
 * <p>
 * The search reads its own stream of the item, never the one the viewer paints
 * from.
 */
public final class HexSearchJob {

    private static final Logger LOGGER = LoggerFactory.getLogger(HexSearchJob.class);

    /** Most matches kept (legacy {@code max_terms}). */
    public static final int MAX_TERMS = 10000;
    /** Buffer of the sliding search (legacy {@code 4 * 1024}). */
    public static final int BUFFER_LENGTH = 4 * 1024;
    /** Delay before the progress window shows (legacy {@code ProgressDialog} default). */
    static final int POPUP_DELAY_MS = 500;
    /** Shortest interval between two updates of the progress window. */
    private static final long UPDATE_INTERVAL_MS = 100;

    /** SWTBot id of the note of the progress window. */
    public static final String PROGRESS_NOTE_ID = HexViewer.ID_PREFIX + "search.progress.note"; //$NON-NLS-1$
    /** SWTBot id of the cancel button of the progress window. */
    public static final String PROGRESS_CANCEL_ID = HexViewer.ID_PREFIX + "search.progress.cancel"; //$NON-NLS-1$

    /** One match: {@code length} bytes at {@code position}. */
    public record Match(long position, int length) {
    }

    /**
     * What to search: the legacy {@code doSearch} parameters.
     *
     * @param source     content to search (a new stream is opened)
     * @param charset    charset of a text term (ignored for hex)
     * @param term       the term: text, or hexadecimal digits
     * @param offset     position the search starts from
     * @param text       whether {@code term} is text ({@code false}: hexadecimal)
     * @param ignoreCase case-insensitive text search
     * @param maxHits    stop after this many matches (at most {@value #MAX_TERMS})
     */
    public record Request(IStreamSource source, Charset charset, String term, long offset, boolean text,
            boolean ignoreCase, int maxHits) {
    }

    /** Outcome of a search: the matches, sorted by position, and whether the user canceled it. */
    public record Result(List<Match> matches, boolean canceled) {
    }

    /** Progress and cancellation of {@link Algorithm#search}. Called on the searching thread. */
    public interface Monitor {

        /** A monitor that never cancels and ignores the progress. */
        Monitor NONE = new Monitor() {
            @Override
            public boolean isCanceled() {
                return false;
            }

            @Override
            public void progress(long position, long size, int hits, long timeLeftMillis) {
                // nothing
            }
        };

        /** Whether the search must stop (it then returns the matches found so far). */
        boolean isCanceled();

        /**
         * Called after each buffer.
         *
         * @param position       next position to scan
         * @param size           size of the content
         * @param hits           matches found so far
         * @param timeLeftMillis estimated time left, or -1 before the first estimate
         */
        void progress(long position, long size, int hits, long timeLeftMillis);
    }

    private final Shell parent;
    private final Request request;
    private final Consumer<Result> done;
    private volatile boolean userCanceled;
    private volatile boolean discarded;
    private volatile boolean finished;
    private Job job;
    private Shell progressShell;
    private Label note;
    private ProgressBar bar;
    /** Last update posted to the UI thread (searching thread only). */
    private long lastUpdate;

    /**
     * @param parent  shell the progress window belongs to
     * @param request what to search
     * @param done    receives the result on the UI thread, unless the search
     *                is {@linkplain #discard() discarded}
     */
    public HexSearchJob(Shell parent, Request request, Consumer<Result> done) {
        this.parent = parent;
        this.request = request;
        this.done = done;
    }

    /** Starts the search and, after {@value #POPUP_DELAY_MS} ms, the progress window. UI thread. */
    public void schedule() {
        Display display = parent.getDisplay();
        Job searchJob = Job.create("Search the hex viewer content", (IProgressMonitor monitor) -> { //$NON-NLS-1$
            run(monitor, display);
            return discarded ? Status.CANCEL_STATUS : Status.OK_STATUS;
        });
        searchJob.setSystem(true);
        searchJob.setPriority(Job.LONG);
        job = searchJob;
        searchJob.schedule();
        display.timerExec(POPUP_DELAY_MS, this::openProgress);
    }

    /**
     * Drops the search without applying its result (a new item was loaded or
     * the viewer was cleared). UI thread.
     */
    public void discard() {
        discarded = true;
        Job current = job;
        if (current != null) {
            current.cancel();
        }
        closeProgress();
    }

    /** Whether the result was delivered or the search discarded. */
    public boolean isDone() {
        return finished || discarded;
    }

    private void run(IProgressMonitor progressMonitor, Display display) {
        List<Match> matches;
        SeekableInputStream data = null;
        try {
            data = request.source().getSeekableInputStream();
            matches = Algorithm.search(data, request.charset(), Set.of(request.term()), request.offset(),
                    request.text(), request.ignoreCase(), request.maxHits(), new Monitor() {
                        @Override
                        public boolean isCanceled() {
                            return userCanceled || discarded || progressMonitor.isCanceled();
                        }

                        @Override
                        public void progress(long position, long size, int hits, long timeLeftMillis) {
                            postProgress(display, position, size, hits, timeLeftMillis);
                        }
                    });
        } catch (IOException | RuntimeException e) {
            if (!discarded) {
                LOGGER.warn("Could not search the content of the hex viewer", e);
            }
            matches = List.of();
        } finally {
            IOUtil.closeQuietly(data);
        }
        if (discarded || display.isDisposed()) {
            return;
        }
        List<Match> found = matches;
        boolean canceled = userCanceled;
        display.asyncExec(() -> {
            closeProgress();
            if (!discarded) {
                finished = true;
                done.accept(new Result(found, canceled));
            }
        });
    }

    // ------------------------------------------------------------------
    // progress window (legacy ProgressDialog with two lines of note)

    private void openProgress() {
        if (finished || discarded || parent.isDisposed() || progressShell != null) {
            return;
        }
        progressShell = new Shell(parent, SWT.DIALOG_TRIM | SWT.MODELESS);
        progressShell.setText(HexViewer.text("ProgressDialog.Progress")); //$NON-NLS-1$
        progressShell.setLayout(new GridLayout(1, false));
        note = new Label(progressShell, SWT.WRAP);
        note.setText(HexViewer.text("ProgressDialog.Searching")); //$NON-NLS-1$
        GridData noteData = new GridData(SWT.FILL, SWT.TOP, true, false);
        noteData.widthHint = 240;
        noteData.heightHint = note.computeSize(SWT.DEFAULT, SWT.DEFAULT).y * 2;
        note.setLayoutData(noteData);
        note.setData(HexViewer.SWTBOT_KEY, PROGRESS_NOTE_ID);
        bar = new ProgressBar(progressShell, SWT.HORIZONTAL);
        bar.setMinimum(0);
        bar.setMaximum(100);
        bar.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));
        Button cancel = new Button(progressShell, SWT.PUSH);
        cancel.setText(HexViewer.text("ProgressDialog.Cancel")); //$NON-NLS-1$
        cancel.setLayoutData(new GridData(SWT.END, SWT.TOP, false, false));
        cancel.setData(HexViewer.SWTBOT_KEY, PROGRESS_CANCEL_ID);
        cancel.addListener(SWT.Selection, event -> {
            // legacy: the search stops and shows the matches found so far
            userCanceled = true;
            closeProgress();
        });
        progressShell.pack();
        Rectangle owner = parent.getBounds();
        Point own = progressShell.getSize();
        progressShell.setLocation(owner.x + (owner.width - own.x) / 2, owner.y + (owner.height - own.y) / 2);
        progressShell.open();
    }

    private void postProgress(Display display, long position, long size, int hits, long timeLeftMillis) {
        long now = System.currentTimeMillis();
        if (now - lastUpdate < UPDATE_INTERVAL_MS || display.isDisposed()) {
            return;
        }
        lastUpdate = now;
        int percent = size <= 0 ? 0 : (int) Math.min(100, (position + 1) * 100 / size);
        String text = noteText(hits, timeLeftMillis);
        display.asyncExec(() -> {
            if (progressShell != null && !progressShell.isDisposed()) {
                note.setText(text);
                bar.setSelection(percent);
            }
        });
    }

    /** Legacy note: the hits found and, after the first second, the time left. */
    static String noteText(int hits, long timeLeftMillis) {
        String text = hits + " " + HexViewer.desktopText("HexSearcherImpl.hits"); //$NON-NLS-1$ //$NON-NLS-2$
        if (timeLeftMillis >= 0) {
            text += "\n" + HexViewer.desktopText("HexSearcherImpl.timeLeft") + ": " //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    + Algorithm.formatTime(timeLeftMillis);
        }
        return text;
    }

    private void closeProgress() {
        Shell shell = progressShell;
        if (shell != null && !shell.isDisposed()) {
            shell.dispose();
        }
    }

    // ------------------------------------------------------------------

    /**
     * The legacy algorithm, with no UI and no Eclipse dependency so that the
     * harness compares it with the legacy KMP headless.
     *
     * <p>
     * Legacy behaviors kept on purpose (they define "the same positions"): the
     * scan window of each buffer is {@code bufferLength + term.length() - 1}
     * bytes, the term length counted in characters; a text match is
     * {@code term.length()} bytes long; the case-insensitive comparison
     * upper-cases each byte as a {@code char}; at most {@value #MAX_TERMS}
     * matches are kept; a canceled search keeps the matches it found.
     */
    public static final class Algorithm {

        /** Time left the legacy searcher reported when it could not estimate it. */
        private static final long UNKNOWN_TIME_LEFT_MS = 359999000L;

        private Algorithm() {
        }

        /**
         * Searches {@code terms} in {@code data} from {@code offset}: the loop
         * of the legacy {@code HexSearcherImpl.GetResultsSearch.doInBackground},
         * unchanged.
         *
         * @return the matches, sorted by position
         */
        public static List<Match> search(SeekableInputStream data, Charset charset, Set<String> terms, long offset,
                boolean searchString, boolean ignoreCaseSearch, int maxHits, Monitor monitor) throws IOException {
            long dataSize = data.size();
            boolean interrupted = false;
            List<Match> found = new ArrayList<>();
            long position = offset;

            Set<String> words = new HashSet<>(terms);
            int maxTermLength = -1;
            for (String term : words) {
                maxTermLength = Math.max(maxTermLength, term.length());
            }
            int bufferLength = Math.max(BUFFER_LENGTH, maxTermLength);
            byte[] buffer = new byte[bufferLength + Math.max(maxTermLength, 0)];

            long start = System.currentTimeMillis();
            long bytesInOneSecond = 0;
            long timeLeft = -1;

            SEARCH: while (position < dataSize - bufferLength) {
                int chunk = bufferLength + maxTermLength;
                data.seek(position);
                int read = data.readNBytes(buffer, 0, chunk);
                for (String term : words) {
                    if (read > 0) {
                        byte[] needle = searchString ? term.getBytes(charset) : hexStringToByteArray(term);
                        for (int off : searchBytes(needle, buffer, bufferLength + term.length() - 1,
                                searchString && ignoreCaseSearch)) {
                            if (found.size() != MAX_TERMS) {
                                found.add(new Match(position + off, searchString ? term.length() : needle.length));
                            }
                            if (found.size() == maxHits) {
                                interrupted = true;
                                break SEARCH;
                            }
                        }
                    }
                }
                position += bufferLength;
                long elapsed = System.currentTimeMillis() - start;
                bytesInOneSecond += bufferLength;
                if (elapsed >= 1000) {
                    timeLeft = bytesInOneSecond != 0
                            ? (long) (((double) dataSize - (double) position)
                                    / (((double) bytesInOneSecond / 1000) / ((double) elapsed / 1000)))
                            : UNKNOWN_TIME_LEFT_MS;
                    bytesInOneSecond = 0;
                    start = System.currentTimeMillis();
                }
                monitor.progress(position, dataSize, found.size(), timeLeft);
                if (monitor.isCanceled()) {
                    interrupted = true;
                    break;
                }
            }

            // the bytes left after the last full buffer
            int tail = (int) (dataSize - position);
            LEFT: if (!interrupted && tail > 0) {
                data.seek(position);
                int read = data.readNBytes(buffer, 0, tail);
                if (read > 0) {
                    for (String term : words) {
                        byte[] needle = searchString ? term.getBytes(charset) : hexStringToByteArray(term);
                        for (int off : searchBytes(needle, buffer, tail, searchString && ignoreCaseSearch)) {
                            if (found.size() != MAX_TERMS) {
                                found.add(new Match(position + off, searchString ? term.length() : needle.length));
                            }
                            if (found.size() == maxHits) {
                                break LEFT;
                            }
                        }
                    }
                }
            }
            found.sort((a, b) -> Long.compare(a.position(), b.position()));
            return found;
        }

        /** Legacy {@code hexStringToByteArray}: spaces dropped, an odd count of digits gets a leading zero. */
        public static byte[] hexStringToByteArray(String s) {
            s = s.replace(" ", ""); //$NON-NLS-1$ //$NON-NLS-2$
            if (s.length() % 2 != 0) {
                s = "0" + s; //$NON-NLS-1$
            }
            int len = s.length();
            byte[] data = new byte[len / 2];
            for (int i = 0; i < len; i += 2) {
                data[i / 2] = (byte) ((Character.digit(s.charAt(i), 16) << 4) + Character.digit(s.charAt(i + 1), 16));
            }
            return data;
        }

        /**
         * All occurrences of {@code word} in the first {@code length} bytes of
         * {@code sentence}: the KMP of the legacy
         * {@code HexSearcherImpl.searchBytes} (source
         * https://gist.github.com/anuvrat/2382245, with the variable sentence
         * length and the case option of the legacy code). An empty word, which
         * the search dialog never passes, finds nothing.
         */
        public static List<Integer> searchBytes(byte[] word, byte[] sentence, int length, boolean ignoreCaseSearch) {
            List<Integer> matchedIndices = new ArrayList<>();
            if (word.length == 0) {
                return matchedIndices;
            }
            int wordLength = word.length;
            int beginMatch = 0;
            int idxWord = 0;
            List<Integer> partialTable = createPartialMatchTable(word);
            while (beginMatch + idxWord < length) {
                byte wordChar;
                byte sentenceChar;
                if (ignoreCaseSearch) {
                    wordChar = (byte) Character.toUpperCase((char) word[idxWord]);
                    sentenceChar = (byte) Character.toUpperCase((char) sentence[beginMatch + idxWord]);
                } else {
                    wordChar = word[idxWord];
                    sentenceChar = sentence[beginMatch + idxWord];
                }
                if (wordChar == sentenceChar) {
                    if (idxWord == wordLength - 1) {
                        matchedIndices.add(beginMatch);
                        beginMatch = beginMatch + idxWord - partialTable.get(idxWord);
                        idxWord = partialTable.get(idxWord) > -1 ? partialTable.get(idxWord) : 0;
                    } else {
                        idxWord++;
                    }
                } else {
                    beginMatch = beginMatch + idxWord - partialTable.get(idxWord);
                    idxWord = partialTable.get(idxWord) > -1 ? partialTable.get(idxWord) : 0;
                }
            }
            return matchedIndices;
        }

        /** Partial match table of the legacy KMP ({@code HexSearcherImpl.createPartialMatchTable}). */
        public static List<Integer> createPartialMatchTable(byte[] word) {
            if (word.length == 0) {
                return Collections.emptyList();
            }
            List<Integer> partialTable = new ArrayList<>(word.length + 1);
            partialTable.add(-1);
            partialTable.add(0);
            byte firstChar = word[0];
            for (int idx = 1; idx < word.length; idx++) {
                int prevVal = partialTable.get(idx);
                if (prevVal == 0) {
                    partialTable.add(word[idx] == firstChar ? 1 : 0);
                } else if (word[idx] == word[prevVal]) {
                    partialTable.add(prevVal + 1);
                } else {
                    partialTable.add(0);
                }
            }
            return partialTable;
        }

        /** Legacy {@code formatTime}: {@code hh:mm:ss} of a duration in milliseconds. */
        public static String formatTime(long time) {
            time /= 1000;
            long hours = time / 3600;
            long minutes = (time % 3600) / 60;
            long seconds = time % 60;
            return two(hours) + ":" + two(minutes) + ":" + two(seconds); //$NON-NLS-1$ //$NON-NLS-2$
        }

        private static String two(long value) {
            return value < 10 ? "0" + value : Long.toString(value); //$NON-NLS-1$
        }
    }
}
