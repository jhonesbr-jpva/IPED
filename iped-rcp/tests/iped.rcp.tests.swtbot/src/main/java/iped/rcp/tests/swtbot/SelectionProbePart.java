package iped.rcp.tests.swtbot;

import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.workbench.modeling.ESelectionService;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.List;

import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;

import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;

/**
 * A part as an extension would write it, made by
 * {@code SelectionServiceMirrorTest} (task T253): a list of items whose
 * selection goes to the {@code ESelectionService} of e4 and nowhere else, a new
 * {@link SelectionContext} for each selection, as the ui-extension-api contract
 * says. Never in the application model: the test adds it to a part stack and
 * removes it.
 */
public class SelectionProbePart {

    /** Contribution URI of this part. */
    public static final String CONTRIBUTION_URI = "bundleclass://iped.rcp.tests.swtbot/iped.rcp.tests.swtbot.SelectionProbePart"; //$NON-NLS-1$

    @Inject
    private ESelectionService selectionService;

    @Inject
    private MPart part;

    private List list;

    @PostConstruct
    public void create(Composite parent) {
        list = new List(parent, SWT.SINGLE | SWT.BORDER);
        list.addListener(SWT.Selection, event -> publish());
    }

    /** The selected item, or none, as a new selection of this part. */
    private void publish() {
        int row = list.getSelectionIndex();
        ItemId item = row < 0 ? null : (ItemId) list.getData(list.getItem(row));
        selectionService.setSelection(new SelectionContext(item,
                item == null ? java.util.List.of() : java.util.List.of(item), part.getElementId()));
    }

    /**
     * UI thread: selects {@code item} in the list, as a click on its row does
     * ({@code null}: takes the selection off), then the selection event.
     */
    void choose(ItemId item) {
        if (item == null) {
            list.deselectAll();
        } else {
            String label = item.sourceId() + ":" + item.id(); //$NON-NLS-1$
            if (list.indexOf(label) < 0) {
                list.add(label);
                list.setData(label, item);
            }
            list.setSelection(list.indexOf(label));
        }
        list.notifyListeners(SWT.Selection, new Event());
    }
}
