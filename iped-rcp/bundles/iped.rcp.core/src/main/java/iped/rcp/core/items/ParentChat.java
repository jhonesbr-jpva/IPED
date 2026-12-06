package iped.rcp.core.items;

import iped.data.IIPEDSource;
import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.ItemId;
import iped.parsers.vcard.VCardParser;
import iped.properties.ExtraProperties;
import iped.properties.MediaTypes;

/**
 * "Go to chat" of the results context menu (task T153, inventory TA-06;
 * legacy {@code MenuClass.java:276-285} and {@code MenuListener.java:476-491}):
 * which items have it and the chat it goes to. Headless; any thread.
 */
public final class ParentChat {

    private ParentChat() {
    }

    /**
     * Whether "Go to chat" is enabled for {@code item} (legacy
     * {@code enableGoToChat}): a chat message, an instant message of a UFED
     * report, or a vCard with a sender and a recipient.
     */
    public static boolean isEnabledFor(IItem item) {
        if (item == null || item.getMediaType() == null) {
            return false;
        }
        return MediaTypes.isInstanceOf(item.getMediaType(), MediaTypes.CHAT_MESSAGE_MIME)
                || MediaTypes.UFED_MESSAGE_MIME.equals(item.getMediaType())
                || (VCardParser.VCARD_MIME.equals(item.getMediaType()) && item.getMetadata() != null
                        && item.getMetadata().get(ExtraProperties.COMMUNICATION_FROM) != null
                        && item.getMetadata().get(ExtraProperties.COMMUNICATION_TO) != null);
    }

    /**
     * The chat of {@code item}: its parent in its own case (legacy
     * {@code atomicSource.getParentId}), or {@code null} when it has none
     * (legacy "Parent chat not found").
     */
    public static IItemId chatOf(IPEDMultiSource source, IItemId item) {
        IIPEDSource atomic = source.getAtomicSourceBySourceId(item.getSourceId());
        int chatId = atomic.getParentId(item.getId());
        return chatId == -1 ? null : new ItemId(item.getSourceId(), chatId);
    }

    /**
     * The position of {@code item} in the view of its chat (legacy
     * {@code ExtraProperties.PARENT_VIEW_POSITION}, the element id the chat
     * viewer scrolls to), or {@code null}.
     */
    public static String positionIn(IItem item) {
        return item == null || item.getMetadata() == null ? null
                : item.getMetadata().get(ExtraProperties.PARENT_VIEW_POSITION);
    }
}
