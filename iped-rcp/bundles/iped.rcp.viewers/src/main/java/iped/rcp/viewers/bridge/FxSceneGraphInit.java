package iped.rcp.viewers.bridge;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Initializes the JavaFX scene graph base class before a bridged legacy
 * component that builds a {@code JFXPanel} - the {@code iped-geo} map until
 * task T137 (the legacy metadata viewer was one too, until task T131) - so that the
 * component cannot lock the EDT against the JavaFX Application Thread. Debt of
 * the bridge, removed with it (task T143).
 *
 * <p>
 * JavaFX pairs {@code javafx.scene.Node} with its accessor class
 * {@code com.sun.javafx.scene.NodeHelper}, and the static initializer of each
 * one initializes the other: {@code Node} installs its accessor in
 * {@code NodeHelper}, and {@code NodeHelper} forces the initialization of
 * {@code Node}. The legacy components reach the pair from two threads at once
 * while JavaFX is still cold: the JavaFX thread from the {@code Node} side,
 * with the scene they post to it (the {@code new WebView()} of
 * {@code MapCanvasOpenStreet}, the tab pane of {@code MetadataViewer}), and the
 * EDT from the {@code NodeHelper} side, when their {@code JFXPanel} is added to
 * a showing container ({@code JFXPanel.addNotify} calls
 * {@code SwingNodeHelper}, a {@code NodeHelper}). Each thread then holds the
 * initialization of one class of the pair and waits for the other forever: the
 * EDT, and with it every bridged view, never runs again (the hung full suite of
 * checkpoint s2 of wave 5 lane C, in the map). Until task T135 the legacy
 * e-mail viewer of the preview started JavaFX and built its scene as soon as
 * the preview existed, long before any of these components, and closed the
 * race by accident; since T135 the preview starts no JavaFX, and the map (and,
 * until T131, the metadata viewer) can be the first JavaFX user of the process.
 *
 * <p>
 * {@link #initialize(Class)} initializes {@code Node} on the calling thread,
 * which takes the pair in the order the JavaFX thread takes it ({@code Node},
 * then {@code NodeHelper} from inside it). Called on the EDT before the legacy
 * component exists, it completes before the race can start; and should the
 * JavaFX thread already be initializing {@code Node} (another legacy
 * component), the call only waits for that initialization to end, which needs
 * nothing the calling thread holds. Initializing {@code Node} creates the
 * JavaFX toolkit instance ({@code Toolkit.getToolkit()}, as any scene graph
 * class does on any thread) without starting the platform: the
 * {@code JFXPanel} of the legacy component starts it, as before.
 */
public final class FxSceneGraphInit {

    private static final Logger LOGGER = LoggerFactory.getLogger(FxSceneGraphInit.class);

    /** The scene graph base class, the side of the pair the JavaFX thread takes first. */
    static final String NODE_CLASS = "javafx.scene.Node"; //$NON-NLS-1$

    /** Set once {@code Node} is initialized in this process. */
    private static volatile boolean initialized;

    private FxSceneGraphInit() {
    }

    /**
     * Initializes {@code javafx.scene.Node} (and with it its accessor class)
     * on the calling thread, unless that was already done. Call it on the
     * thread that builds the legacy JavaFX component (the EDT), before
     * building it.
     *
     * @param legacyFxUser a class of the legacy component; its class loader
     *                     resolves JavaFX as the component does
     * @return {@code true} when {@code Node} is initialized; {@code false}
     *         when JavaFX is missing or its initialization failed (logged; the
     *         legacy component then fails as it did before, and its host
     *         degrades)
     */
    public static boolean initialize(Class<?> legacyFxUser) {
        if (initialized) {
            return true;
        }
        try {
            Class.forName(NODE_CLASS, true, legacyFxUser.getClassLoader());
            initialized = true;
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            LOGGER.warn("Could not initialize the JavaFX scene graph before {}", legacyFxUser.getName(), e); //$NON-NLS-1$
            return false;
        }
    }
}
