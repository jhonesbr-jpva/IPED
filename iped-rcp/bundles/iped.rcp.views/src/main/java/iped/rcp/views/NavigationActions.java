package iped.rcp.views;

import java.util.List;

import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EModelService;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ParentChat;
import iped.rcp.core.items.ViewerScroll;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.trees.EvidenceTreePart;

/**
 * The items of the results context menu that go to other views (task T153,
 * inventory FI-02 and TA-06): "Manage filters", "Go to parent" and "Go to
 * chat". UI thread.
 */
final class NavigationActions {

    private static final Logger LOGGER = LoggerFactory.getLogger(NavigationActions.class);

    /** The part of the evidence tree. */
    static final String EVIDENCE_PART_ID = "iped.rcp.views.part.evidencetree";

    /** The part of the filters panel, with the saved filters. */
    static final String FILTERS_PART_ID = "iped.rcp.views.part.filterspanel";

    /**
     * Origin of the selection "Go to chat" publishes: the content viewers show
     * the chat, and the results views keep their rows and the related items
     * tables ({@link AuxTablesPart}) those of the message, as the legacy loads
     * the chat in the viewers only ({@code FileProcessor} without
     * {@code listRelated}).
     */
    static final String GO_TO_CHAT_ORIGIN = "iped.rcp.views.results.goToChat";

    private NavigationActions() {
    }

    /**
     * "Manage filters" (legacy {@code MenuListener.java:386-388}, which shows
     * the dialog of the saved filters, {@code FilterManager}): activates the
     * filters panel, whose list of saved filters takes the focus.
     */
    static void manageFilters(MApplication application) {
        showPart(application, FILTERS_PART_ID, PartState.ACTIVATE);
    }

    /**
     * "Go to parent" (legacy {@code MenuListener.java:390-397} and
     * {@code TreeListener.navigateToParent}): brings the evidence tree to the
     * front and selects the folder of the parent of {@code item} there, which
     * filters the results and shows the folder in the viewers.
     */
    static void goToParent(ItemId item, MApplication application) {
        if (item == null) {
            return;
        }
        Object tree = showPart(application, EVIDENCE_PART_ID, PartState.VISIBLE);
        if (tree instanceof EvidenceTreePart evidence) {
            evidence.navigateToParent(item);
        }
    }

    /**
     * Whether "Go to chat" is enabled for {@code item} (legacy
     * {@code MenuClass.java:278-283}, {@link ParentChat#isEnabledFor}).
     */
    static boolean hasChat(ItemId item, ICaseSessionManager sessions) {
        CaseSession session = item == null ? null : sessions.getSession();
        if (session == null) {
            return false;
        }
        try {
            return ParentChat.isEnabledFor(session.getSource().getItemByItemId(engineId(item)));
        } catch (RuntimeException e) {
            LOGGER.debug("Could not read item {}: {}", item, e.toString()); //$NON-NLS-1$
            return false;
        }
    }

    /**
     * "Go to chat" (legacy {@code MenuListener.java:476-491}): shows the chat
     * of {@code item} in the content viewers, without changing the rows of the
     * results views nor the related items, or the legacy "Parent chat not
     * found" message. As in the legacy, the chat viewer scrolls to the element
     * of the message ({@link ParentChat#positionIn}, the legacy
     * {@code setElementIDToScroll}): since task T134 the request goes to the
     * application context right before the selection of the chat
     * ({@link ViewerScroll}, inventory TA-06).
     */
    static void goToChat(Shell shell, ItemId item, ICaseSessionManager sessions, MApplication application) {
        CaseSession session = item == null ? null : sessions.getSession();
        if (session == null) {
            return;
        }
        IItemId chat;
        String position = null;
        try {
            IPEDMultiSource source = session.getSource();
            chat = ParentChat.chatOf(source, engineId(item));
            if (chat != null) {
                position = ParentChat.positionIn(source.getItemByItemId(engineId(item)));
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Could not find the chat of item {}", item, e);
            chat = null;
        }
        if (chat == null) {
            MessageDialog.openInformation(shell, Messages.getString("MenuClass.GoToChat", new Object[0]), //$NON-NLS-1$
                    Messages.getString("MenuListener.ChatNotFound", new Object[0])); //$NON-NLS-1$
            return;
        }
        ItemId chatId = new ItemId(chat.getSourceId(), chat.getId());
        SelectionContext context = new SelectionContext(chatId, List.of(chatId), GO_TO_CHAT_ORIGIN);
        // the chat viewer scrolls to the message (task T134, legacy setElementIDToScroll)
        application.getContext().set(ViewerScroll.KEY, ViewerScroll.of(context, ViewerScroll.byId(position)));
        application.getContext().set(UiEventTopics.SELECTION_KEY, context);
    }

    /**
     * Shows the part {@code partId} of the window that has it, creating it
     * when it was never shown.
     *
     * @return the object of the part, or {@code null}
     */
    static Object showPart(MApplication application, String partId, PartState state) {
        EModelService models = application.getContext().get(EModelService.class);
        if (models == null) {
            return null;
        }
        for (MWindow window : application.getChildren()) {
            List<MPart> found = models.findElements(window, partId, MPart.class, null);
            if (found.isEmpty() || window.getContext() == null) {
                continue;
            }
            EPartService parts = window.getContext().get(EPartService.class);
            MPart shown = parts == null ? null : parts.showPart(found.get(0), state);
            return shown == null ? null : shown.getObject();
        }
        LOGGER.warn("Part {} not found in the application model", partId);
        return null;
    }

    private static iped.engine.data.ItemId engineId(ItemId item) {
        return new iped.engine.data.ItemId(item.sourceId(), item.id());
    }
}
