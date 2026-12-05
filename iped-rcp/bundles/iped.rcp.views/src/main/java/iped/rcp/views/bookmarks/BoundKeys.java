package iped.rcp.views.bookmarks;

import java.util.HashSet;
import java.util.Set;

import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.commands.MBindingTable;
import org.eclipse.e4.ui.model.application.commands.MKeyBinding;
import org.eclipse.jface.bindings.keys.KeySequence;
import org.eclipse.jface.bindings.keys.KeyStroke;
import org.eclipse.jface.bindings.keys.ParseException;
import org.eclipse.jface.bindings.keys.SWTKeySupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The keys of the key bindings of the application model (task T108): a key
 * that the workbench window binds (Ctrl+B opens the bookmark manager, Ctrl+Q
 * exits) never reaches the results table or the gallery, so the bookmark
 * manager does not give it to a bookmark ({@link BookmarkKeys.ListKey#RESERVED}).
 * The bindings of the window context are not active in dialogs, so the
 * manager's list does receive those keys.
 */
public final class BoundKeys {

    private static final Logger LOGGER = LoggerFactory.getLogger(BoundKeys.class);

    private BoundKeys() {
    }

    /**
     * The first key of every key binding of the model, as normalized SWT
     * accelerators ({@link BookmarkKeys#normalize(int)}): the binding
     * dispatcher takes the first key of a sequence before any widget sees it.
     */
    public static Set<Integer> of(MApplication application) {
        Set<Integer> accelerators = new HashSet<>();
        if (application == null) {
            return accelerators;
        }
        for (MBindingTable table : application.getBindingTables()) {
            for (MKeyBinding binding : table.getBindings()) {
                try {
                    KeyStroke[] strokes = KeySequence.getInstance(binding.getKeySequence()).getKeyStrokes();
                    if (strokes.length > 0) {
                        accelerators.add(
                                BookmarkKeys.normalize(SWTKeySupport.convertKeyStrokeToAccelerator(strokes[0])));
                    }
                } catch (ParseException | RuntimeException e) {
                    LOGGER.debug("Ignoring the key binding '{}': {}", binding.getKeySequence(), e.toString());
                }
            }
        }
        return accelerators;
    }
}
