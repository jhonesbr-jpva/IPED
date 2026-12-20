package iped.rcp.viewers.cad;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.io.IStreamSource;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.SessionTempFiles;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.HitNavigator;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;

/**
 * The CAD viewer of the Preview (task T095; inventory VW-08, VW-10 and VW-35):
 * the legacy {@code CADViewer} in SWT ({@code CADViewer.java:40-55,63-124}).
 * For an AutoCAD drawing (the DWG types of the legacy viewer; DXF goes to the
 * Office viewer, as the DXF line of the legacy list is commented out) the
 * Preview shows the button of the legacy viewer (the legacy label
 * {@code ExternalViewer.Open} of the viewer catalog); the load copies the
 * drawing into the session folder ({@code SessionTempFiles}, a {@code .dwg}
 * named {@code cad-<n>.dwg}), and the button runs the external CAD viewer of
 * the installation on that copy ({@link CadLauncher}: CaffViewer, a Swing
 * application in another process, with the Java runtime of the installation,
 * divergence DV-20), from a Job. The copy goes when another drawing replaces
 * it, when the viewer is cleared and when it is disposed, as the legacy viewer
 * deleted its temporary file ("opened caffviewer does not need it to work");
 * one CaffViewer still reading it keeps it, and the session folder goes with
 * the process.
 *
 * <p>
 * Without CaffViewer in the installation, the button is disabled and the
 * localized notice {@value #MISSING_KEY} says so (inventory VW-10); the drawing
 * is not copied. The legacy button stayed enabled and its command failed
 * silently.
 *
 * <p>
 * Hits: as the legacy viewer, which kept the default
 * {@code AbstractViewer.getHitsSupported()} (0) with an empty
 * {@code scrollToNextHit}, previous/next are enabled with a query and do
 * nothing. "Copy viewer image" copies nothing, as the legacy empty
 * {@code copyScreen}.
 */
public final class CadContentViewer implements ContentViewer {

    private static final Logger LOGGER = LoggerFactory.getLogger(CadContentViewer.class);

    /** The id of the viewer. */
    public static final String ID = "cad"; //$NON-NLS-1$

    /** The types of the legacy viewer, compared exactly ({@code CADViewer.isSupportedType}). */
    public static final Set<String> TYPES = Set.of("application/acad", //$NON-NLS-1$
            "application/x-acad", //$NON-NLS-1$
            "application/autocad_dwg", //$NON-NLS-1$
            "image/x-dwg", //$NON-NLS-1$
            "application/dwg", //$NON-NLS-1$
            "application/x-dwg", //$NON-NLS-1$
            "application/x-autocad", //$NON-NLS-1$
            "image/vnd.dwg", //$NON-NLS-1$
            "drawing/dwg"); //$NON-NLS-1$

    /** SWTBot widget id key. */
    static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key"; //$NON-NLS-1$

    /** SWTBot id of the button that opens the drawing in the external viewer. */
    public static final String OPEN_ID = "iped.rcp.viewers.cad.open"; //$NON-NLS-1$

    /** SWTBot id of the notice of a missing external viewer. */
    public static final String MISSING_ID = "iped.rcp.viewers.cad.missing"; //$NON-NLS-1$

    /** The catalog of the legacy texts of the viewers. */
    static final String VIEWER_BUNDLE = "iped-viewer-messages"; //$NON-NLS-1$

    /** The legacy label of the button. */
    public static final String OPEN_KEY = "ExternalViewer.Open"; //$NON-NLS-1$

    /** The notice of a missing external viewer (desktop catalogs, no {@code MessageFormat}). */
    public static final String MISSING_KEY = "RcpCad.Missing"; //$NON-NLS-1$

    /** The prefix of the copies in the session folder. */
    static final String PREFIX = "cad-"; //$NON-NLS-1$

    /** The extension of the copies (legacy {@code File.createTempFile("IPED", ".dwg")}). */
    static final String EXTENSION = ".dwg"; //$NON-NLS-1$

    private static final int BUFFER_SIZE = 1 << 16;

    /** Starts the external viewer with a command; replaced by the UI tests, which never start it. */
    private static volatile Predicate<List<String>> starter = CadContentViewer::start;

    /** What the last {@code prepare} made for one input. */
    private record Prepared(long stamp, Path copy, Optional<CadLauncher.Installation> viewer) {
    }

    private final Object lock = new Object();
    private final HitNavigator hits = new NoHits();

    private Composite root;
    private Button openButton;
    private Label missing;
    /** The copy of the last {@code prepare}, until {@code show} takes it. */
    private Prepared prepared;
    /** What is shown. UI thread. */
    private Prepared shown;
    private String shownName;
    private volatile boolean disposed;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean supports(String mediaType) {
        return mediaType != null && TYPES.contains(mediaType);
    }

    @Override
    public Control createControl(Composite parent, ViewerHost host) {
        root = new Composite(parent, SWT.NONE);
        root.setLayout(new GridLayout(1, false));
        openButton = new Button(root, SWT.PUSH);
        openButton.setText(Messages.getString(VIEWER_BUNDLE, OPEN_KEY));
        openButton.setData(SWTBOT_KEY, OPEN_ID);
        openButton.setLayoutData(new GridData(SWT.CENTER, SWT.TOP, true, false));
        openButton.setEnabled(false);
        openButton.addListener(SWT.Selection, event -> open());
        missing = new Label(root, SWT.WRAP | SWT.CENTER);
        missing.setText(Messages.getString(MISSING_KEY));
        missing.setData(SWTBOT_KEY, MISSING_ID);
        GridData missingData = new GridData(SWT.FILL, SWT.TOP, true, false);
        missingData.widthHint = 400;
        missingData.exclude = true;
        missing.setLayoutData(missingData);
        missing.setVisible(false);
        return root;
    }

    @Override
    public void prepare(ViewerInput input, IProgressMonitor monitor) throws IOException {
        Optional<CadLauncher.Installation> viewer = CadLauncher.find();
        Path copy = null;
        if (viewer.isPresent()) {
            copy = copy(input.stream(), monitor);
        }
        Prepared made = new Prepared(input.stamp(), copy, viewer);
        Prepared stale;
        synchronized (lock) {
            if (disposed || monitor.isCanceled()) {
                stale = made;
            } else {
                stale = prepared;
                prepared = made;
            }
        }
        if (stale != null) {
            // a copy that will never be shown: its input was superseded
            delete(stale.copy());
        }
    }

    @Override
    public void show(ViewerInput input) {
        Prepared made;
        synchronized (lock) {
            made = prepared != null && prepared.stamp() == input.stamp() ? prepared : null;
            if (made != null) {
                prepared = null;
            }
        }
        if (made == null) {
            LOGGER.debug("Nothing prepared for '{}' in the CAD viewer", input.name()); //$NON-NLS-1$
            return;
        }
        Prepared previous = shown;
        shown = made;
        shownName = input.name();
        if (previous != null) {
            delete(previous.copy());
        }
        boolean available = made.viewer().isPresent();
        openButton.setEnabled(available && made.copy() != null);
        setMissingVisible(!available);
        if (!available) {
            LOGGER.debug("No external CAD viewer ({}) in the installation for '{}'", CadLauncher.CAFFVIEWER_PATH, //$NON-NLS-1$
                    input.name());
        }
    }

    @Override
    public void clear() {
        Prepared previous = shown;
        shown = null;
        shownName = null;
        if (previous != null) {
            delete(previous.copy());
        }
        if (openButton != null && !openButton.isDisposed()) {
            openButton.setEnabled(false);
            setMissingVisible(false);
        }
    }

    @Override
    public void dispose() {
        Prepared stale;
        synchronized (lock) {
            disposed = true;
            stale = prepared;
            prepared = null;
        }
        if (stale != null) {
            delete(stale.copy());
        }
        Prepared previous = shown;
        shown = null;
        if (previous != null) {
            delete(previous.copy());
        }
    }

    @Override
    public HitNavigator hits() {
        return hits;
    }

    /** The button: the external viewer opens the copy, from a Job (legacy {@code actionPerformed}). */
    private void open() {
        Prepared current = shown;
        if (current == null || current.copy() == null || current.viewer().isEmpty()) {
            return;
        }
        List<String> command = current.viewer().get().command(current.copy());
        String name = shownName;
        Job job = Job.create("Open a drawing in the external CAD viewer", monitor -> { //$NON-NLS-1$
            LOGGER.debug("Opening external viewer: {}", command); //$NON-NLS-1$
            if (starter.test(command)) {
                LOGGER.info("External CAD viewer started for {}", name); //$NON-NLS-1$
            }
            return Status.OK_STATUS;
        });
        job.setSystem(true);
        job.schedule();
    }

    private void setMissingVisible(boolean visible) {
        if (missing == null || missing.isDisposed()) {
            return;
        }
        ((GridData) missing.getLayoutData()).exclude = !visible;
        missing.setVisible(visible);
        root.layout(true, true);
    }

    /** Copies the content into the session folder; a cancel deletes the copy. */
    private static Path copy(IStreamSource content, IProgressMonitor monitor) throws IOException {
        if (content == null) {
            return null;
        }
        Path copy = SessionTempFiles.createFile(PREFIX, EXTENSION);
        boolean done = false;
        try (InputStream in = content.getSeekableInputStream(); OutputStream out = Files.newOutputStream(copy)) {
            byte[] buffer = new byte[BUFFER_SIZE];
            for (int read; (read = in.read(buffer)) >= 0;) {
                if (monitor.isCanceled()) {
                    throw new OperationCanceledException();
                }
                out.write(buffer, 0, read);
            }
            done = true;
        } finally {
            if (!done) {
                delete(copy);
            }
        }
        return copy;
    }

    private static void delete(Path copy) {
        if (copy == null) {
            return;
        }
        try {
            Files.deleteIfExists(copy);
        } catch (IOException e) {
            // an external viewer may still read it: the session folder goes with the process
            LOGGER.debug("The copy {} of the CAD viewer stays: {}", copy, e.toString()); //$NON-NLS-1$
        }
    }

    /** Starts the external viewer, its output discarded (legacy {@code IOUtil.ignoreInputStream}). */
    private static boolean start(List<String> command) {
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            process.getOutputStream().close();
            return true;
        } catch (IOException e) {
            LOGGER.warn("Could not start the external CAD viewer {}: {}", command, e.toString()); //$NON-NLS-1$
            return false;
        }
    }

    // ------------------------------------------------------------------
    // test hooks and probes (SWTBot)

    /**
     * Test hook: replaces what starts the external viewer with a command
     * ({@code null}: the process), so the UI tests record the command and never
     * start CaffViewer; answers the previous one.
     */
    public static Predicate<List<String>> setStarter(Predicate<List<String>> newStarter) {
        Predicate<List<String>> previous = starter;
        starter = newStarter == null ? CadContentViewer::start : newStarter;
        return previous;
    }

    /** The copy of the shown drawing, or {@code null}. UI thread. */
    public Path shownCopy() {
        Prepared current = shown;
        return current == null ? null : current.copy();
    }

    /** The external viewer of the shown drawing, or empty. UI thread. */
    public Optional<CadLauncher.Installation> shownViewer() {
        Prepared current = shown;
        return current == null ? Optional.empty() : current.viewer();
    }

    /** The button. UI thread. */
    public Button openButton() {
        return openButton;
    }

    /** The notice of a missing external viewer, or {@code null} while it is hidden. UI thread. */
    public String missingText() {
        return missing == null || missing.isDisposed() || !missing.getVisible() ? null : missing.getText();
    }

    /** Legacy hits: supported for the query, nothing to move to. */
    private static final class NoHits implements HitNavigator {
        @Override
        public int support() {
            return SUPPORT_QUERY_HITS;
        }

        @Override
        public void next(boolean forward) {
            // as the legacy scrollToNextHit: nothing
        }
    }
}
