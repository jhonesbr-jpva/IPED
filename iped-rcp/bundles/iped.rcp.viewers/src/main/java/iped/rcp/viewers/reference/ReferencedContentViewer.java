package iped.rcp.viewers.reference;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

import org.apache.tika.Tika;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTException;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.content.TikaManager;
import iped.data.IItem;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.viewers.part.RcpAttachmentSearcher;
import iped.rcp.viewers.reference.ReferenceResolver.Resolution;
import iped.rcp.viewers.spi.ContentRedirect;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.HitNavigator;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;

/**
 * The referenced file viewer of the Preview (task T095; inventory VW-08): the
 * legacy {@code ReferencedFileViewer} over the SWT multi-viewer. For the
 * attachments of chats and e-mails and the entries of the P2P lists, which
 * only point at a file of the case, it shows that file in place of the item,
 * with the viewer of the Preview that renders its content (a
 * {@link ContentRedirect}: the multi-viewer elects that viewer for the input
 * this viewer gives back, as the legacy viewer loaded the referenced content
 * into its {@code MultiViewer}, {@code ReferencedFileViewer.java:138-146}).
 * What is shown follows the legacy rules ({@link ReferenceResolver}): the
 * {@code LINKED_ITEMS} query, with the UFED id query, searched in the open
 * case by the {@link RcpAttachmentSearcher}; the view file, else the preview,
 * else the referenced item itself.
 *
 * <p>
 * When nothing can be shown, the label of the legacy viewer says why (the
 * legacy texts {@code ReferenceViewer.FileNotFound} with the query and
 * {@code ReferenceViewer.NotSupported} with the type, of the viewer catalog)
 * and the action of the Preview runs once the label is shown — the Metadata
 * part comes to the front, as the legacy {@code ViewerController} brought the
 * metadata dock to the front ({@code ViewerController.java:113-115,287-296}).
 * Without a query no label is shown and the action runs; content that is not
 * an item shows nothing, as in the legacy viewer.
 *
 * <p>
 * The referenced item is the viewer's: it is released ({@link IItem#dispose()})
 * once the multi-viewer no longer shows it, after the delay the coordinator
 * gives the items of a superseded input (the viewers have moved on by then),
 * and at once when the viewer is disposed. The legacy viewer released its last
 * referenced item when it was cleared, even while the other viewer still
 * showed it.
 *
 * <p>
 * Hits: as the legacy viewer, which kept the default
 * {@code AbstractViewer.getHitsSupported()} (0) with an empty
 * {@code scrollToNextHit}, previous/next are enabled with a query while the
 * label shows, and do nothing; the viewer that shows the referenced content
 * has its own.
 */
public final class ReferencedContentViewer implements ContentViewer, ContentRedirect {

    private static final Logger LOGGER = LoggerFactory.getLogger(ReferencedContentViewer.class);

    /** The id of the viewer. */
    public static final String ID = "reference"; //$NON-NLS-1$

    /**
     * The media types of the viewer, compared exactly (legacy
     * {@code ReferencedFileViewer.isSupportedType}: the attachments of
     * WhatsApp, Telegram, Skype, Discord, UFED, Windows 10 Mail and Threema
     * and the entries of eMule known.met and part.met, Ares and Shareaza
     * library.dat).
     */
    public static final Set<String> TYPES = Set.of("message/x-whatsapp-attachment", //$NON-NLS-1$
            "message/x-telegram-attachment", //$NON-NLS-1$
            "message/x-skype-attachment", //$NON-NLS-1$
            "message/x-discord-attachment", //$NON-NLS-1$
            "application/x-emule-known-met-entry", //$NON-NLS-1$
            "application/x-emule-part-met-entry", //$NON-NLS-1$
            "application/x-ares-galaxy-entry", //$NON-NLS-1$
            "application/x-shareaza-library-dat-entry", //$NON-NLS-1$
            "application/x-ufed-attachment", //$NON-NLS-1$
            "application/x-win10-mail-attach", //$NON-NLS-1$
            "message/x-threema-attachment"); //$NON-NLS-1$

    /** SWTBot widget id key. */
    static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key"; //$NON-NLS-1$

    /** SWTBot id of the label of a reference that cannot be shown. */
    public static final String LABEL_ID = "iped.rcp.viewers.reference.label"; //$NON-NLS-1$

    /** The catalog of the legacy texts of the viewers. */
    static final String VIEWER_BUNDLE = "iped-viewer-messages"; //$NON-NLS-1$

    /** The legacy text of a reference the case does not have, followed by the query. */
    public static final String NOT_FOUND_KEY = "ReferenceViewer.FileNotFound"; //$NON-NLS-1$

    /** The legacy text of referenced content no viewer renders, followed by its type. */
    public static final String NOT_SUPPORTED_KEY = "ReferenceViewer.NotSupported"; //$NON-NLS-1$

    /**
     * How long a referenced item stays after it is no longer shown: the delay
     * of the items of a superseded input of the coordinator (legacy
     * {@code FileProcessor.java:154,248-260}).
     */
    static final long RELEASE_DELAY_MS = 2_000;

    /**
     * What the last redirection that kept its input here decided, for the show
     * of the same stamp; {@code unsupportedType} is the type of the referenced
     * content no viewer rendered, or {@code null}.
     */
    private record Outcome(long stamp, String text, boolean showMetadata, String unsupportedType) {
    }

    private final ReferenceResolver.Searcher fixedSearcher;
    private final Runnable notShown;
    private final HitNavigator hits = new NoHits();
    /** The referenced items given back and not released yet. */
    private final Set<IItem> held = ConcurrentHashMap.newKeySet();

    private volatile ReferenceResolver.Searcher searcher;
    private volatile ReferenceResolver.Detector detector;
    private volatile Outcome prepared;
    private volatile boolean disposed;
    private Display display;
    private Composite root;
    private Label label;
    /** The input shown by this viewer itself (the label), or {@code null}. UI thread. */
    private ViewerInput shown;

    /**
     * A viewer that searches the case of the session of its host.
     *
     * @param notShown what runs, on the UI thread, once the viewer shows that a
     *                 reference cannot be shown (the Preview brings the
     *                 Metadata part to the front), or {@code null}
     */
    public ReferencedContentViewer(Runnable notShown) {
        this(null, notShown);
    }

    /**
     * @param searcher the searches of the viewer (the tests give a stub), or
     *                 {@code null} for those of the case of the session of the
     *                 host
     * @param notShown what runs, on the UI thread, once the viewer shows that a
     *                 reference cannot be shown, or {@code null}
     */
    public ReferencedContentViewer(ReferenceResolver.Searcher searcher, Runnable notShown) {
        this.fixedSearcher = searcher;
        this.notShown = notShown;
    }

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
        display = parent.getDisplay();
        if (fixedSearcher != null) {
            searcher = fixedSearcher;
        } else {
            ICaseSessionManager sessions = host.getService(ICaseSessionManager.class);
            if (sessions != null) {
                RcpAttachmentSearcher attachments = new RcpAttachmentSearcher(sessions);
                searcher = new ReferenceResolver.Searcher() {
                    @Override
                    public IItem getItem(String luceneQuery) {
                        return attachments.getItem(luceneQuery);
                    }

                    @Override
                    public String escapeQuery(String text) {
                        return attachments.escapeQuery(text);
                    }
                };
            }
        }
        root = new Composite(parent, SWT.NONE);
        root.setLayout(new GridLayout(1, false));
        label = new Label(root, SWT.WRAP | SWT.CENTER);
        label.setData(SWTBOT_KEY, LABEL_ID);
        label.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));
        label.setVisible(false);
        return root;
    }

    @Override
    public ViewerInput redirect(ViewerInput input, Predicate<String> supported, IProgressMonitor monitor)
            throws Exception {
        if (disposed) {
            return null;
        }
        Resolution resolution = ReferenceResolver.resolve(input.stream(), searcher, supported, detector());
        switch (resolution.kind()) {
            case SHOW:
                IItem referenced = resolution.referenced();
                held.add(referenced);
                if (disposed && held.remove(referenced)) {
                    dispose(referenced);
                    return null;
                }
                LOGGER.debug("Referenced item of {}: {} ({})", input.name(), referenced.getName(), //$NON-NLS-1$
                        resolution.mediaType());
                return new ViewerInput(input.stamp(), input.itemId(), input.item(), referenced, resolution.content(),
                        input.mediaType(), resolution.mediaType(), input.highlightTerms(), input.highlightQuery(),
                        input.scrollTarget(), input.originPartId(), referenced.getName());
            case NOT_SUPPORTED:
                // nothing shows the referenced item
                dispose(resolution.referenced());
                prepared = new Outcome(input.stamp(), text(NOT_SUPPORTED_KEY) + resolution.mediaType(), true,
                        resolution.mediaType());
                return null;
            case NOT_FOUND:
                prepared = new Outcome(input.stamp(), text(NOT_FOUND_KEY) + resolution.query(), true, null);
                return null;
            case NO_QUERY:
                prepared = new Outcome(input.stamp(), null, true, null);
                return null;
            default:
                prepared = new Outcome(input.stamp(), null, false, null);
                return null;
        }
    }

    @Override
    public String unsupportedType(ViewerInput input) {
        Outcome outcome = prepared;
        return outcome == null || outcome.stamp() != input.stamp() ? null : outcome.unsupportedType();
    }

    @Override
    public void released(ViewerInput redirected) {
        IItem referenced = redirected.viewItem();
        if (referenced == null || !held.remove(referenced)) {
            return;
        }
        if (disposed) {
            dispose(referenced);
            return;
        }
        Job job = Job.create("Release a referenced item of the Preview", monitor -> { //$NON-NLS-1$
            dispose(referenced);
            return Status.OK_STATUS;
        });
        job.setSystem(true);
        try {
            job.schedule(RELEASE_DELAY_MS);
        } catch (IllegalStateException e) {
            // the job manager is already shut down (the application is exiting)
            dispose(referenced);
        }
    }

    @Override
    public void prepare(ViewerInput input, IProgressMonitor monitor) {
        // what to show was decided by redirect, in the same load
    }

    @Override
    public void show(ViewerInput input) {
        shown = input;
        Outcome outcome = prepared;
        if (outcome == null || outcome.stamp() != input.stamp()) {
            setLabel(null);
            return;
        }
        setLabel(outcome.text());
        if (outcome.showMetadata() && notShown != null) {
            long stamp = input.stamp();
            // as the legacy viewer, once the label shows (SwingUtilities.invokeLater)
            asyncExec(display, () -> {
                ViewerInput current = shown;
                if (!disposed && current != null && current.stamp() == stamp) {
                    notShown.run();
                }
            });
        }
    }

    @Override
    public void clear() {
        shown = null;
        prepared = null;
        setLabel(null);
    }

    @Override
    public void dispose() {
        disposed = true;
        shown = null;
        for (IItem item : held) {
            if (held.remove(item)) {
                dispose(item);
            }
        }
    }

    @Override
    public HitNavigator hits() {
        return hits;
    }

    private void setLabel(String text) {
        if (label == null || label.isDisposed()) {
            return;
        }
        label.setText(text == null ? "" : text); //$NON-NLS-1$
        label.setVisible(text != null);
        root.layout(true, true);
    }

    /** The detection of the types of the referenced content: Tika with the configuration of the case. */
    private ReferenceResolver.Detector detector() {
        ReferenceResolver.Detector current = detector;
        if (current == null) {
            Tika tika;
            try {
                tika = new Tika(TikaManager.getTikaConfig());
            } catch (IllegalStateException e) {
                // no case opened Tika yet: the default configuration, as the legacy new Tika()
                tika = new Tika();
            }
            current = ReferenceResolver.Detector.of(tika);
            detector = current;
        }
        return current;
    }

    private static String text(String key) {
        return Messages.getString(VIEWER_BUNDLE, key);
    }

    private static void dispose(IItem item) {
        if (item == null) {
            return;
        }
        try {
            item.dispose();
        } catch (RuntimeException e) {
            LOGGER.debug("Could not release the referenced item {}: {}", item.getName(), e.toString()); //$NON-NLS-1$
        }
    }

    // ------------------------------------------------------------------
    // probes (SWTBot)

    /** The text of the label, or {@code null} while it is hidden. UI thread. */
    public String labelText() {
        return label == null || label.isDisposed() || !label.getVisible() ? null : label.getText();
    }

    /** The control of the viewer. UI thread. */
    public Composite control() {
        return root;
    }

    /** The referenced items given back and not released yet. */
    public Set<IItem> heldItems() {
        return Set.copyOf(held);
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

    /** Swallows a display gone meanwhile. */
    static void asyncExec(Display display, Runnable runnable) {
        try {
            if (!display.isDisposed()) {
                display.asyncExec(runnable);
            }
        } catch (SWTException e) {
            // the display went meanwhile
        }
    }
}
