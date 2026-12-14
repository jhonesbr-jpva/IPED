package iped.rcp.viewers.part;

import java.util.Objects;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.api.ItemId;
import iped.rcp.core.bookmarks.BookmarkService;

/**
 * The messages selected in the chat viewer (task T112, inventory VW-15;
 * upstream #3018/#3027): the counterpart of the legacy
 * {@code MessageSelectorImpl} ({@code MessageSelectorImpl.java:8-31}) without
 * the {@code App} singleton. The chat is the active item of the shared
 * selection ({@code SelectionContext}, the item the viewers show) in the place
 * of the legacy {@code App.getLastSelectedDoc}, the item the legacy
 * {@code FileProcessor} loaded last; the marks go through the
 * {@link BookmarkService} ({@code IMultiBookmarks.setChatMessageSelected} and
 * the asynchronous {@code saveState}), so they land in the bookmarks file of
 * the case ({@code chatsMsgs}), the one the Swing UI reads.
 *
 * <p>
 * The chat viewer ({@code LinkContentViewer} of task T134) reaches it through
 * {@code msgApp} of its pages ({@code __ipedSelectMsg},
 * {@code __ipedSelectedOf}). Without a chat (nothing selected, no case open)
 * nothing is selected and nothing is written, as the legacy without a last
 * selected document. Reads and writes the bookmarks in memory: any thread.
 */
public final class RcpMessageSelector {

    private static final Logger LOGGER = LoggerFactory.getLogger(RcpMessageSelector.class);

    private final Supplier<ItemId> chat;
    private final Supplier<BookmarkService> bookmarks;

    /**
     * @param chat      the active item of the shared selection, or {@code null}
     *                  when nothing is selected
     * @param bookmarks the bookmark service, or {@code null} when absent
     */
    public RcpMessageSelector(Supplier<ItemId> chat, Supplier<BookmarkService> bookmarks) {
        this.chat = Objects.requireNonNull(chat, "chat"); //$NON-NLS-1$
        this.bookmarks = Objects.requireNonNull(bookmarks, "bookmarks"); //$NON-NLS-1$
    }

    /**
     * Selects or unselects message {@code messageId} of the chat (legacy
     * {@code MessageSelectorImpl.selectMessage}).
     *
     * @return whether it was written: {@code false} without a chat, a message
     *         id or an open case
     */
    public boolean selectMessage(String messageId, boolean selected) {
        ItemId item = chat.get();
        BookmarkService service = bookmarks.get();
        if (item == null || service == null || messageId == null || messageId.isEmpty()) {
            return false;
        }
        try {
            service.setChatMessageSelected(item, messageId, selected);
            return true;
        } catch (RuntimeException e) {
            // the case is closing: the mark goes with it
            LOGGER.debug("Message {} of chat {} not {}: {}", messageId, item, selected ? "selected" : "unselected", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    e.toString());
            return false;
        }
    }

    /**
     * Whether message {@code messageId} of the chat is selected (legacy
     * {@code MessageSelectorImpl.isMessageSelected}); {@code false} without a
     * chat or an open case.
     */
    public boolean isMessageSelected(String messageId) {
        ItemId item = chat.get();
        BookmarkService service = bookmarks.get();
        if (item == null || service == null || messageId == null || messageId.isEmpty()) {
            return false;
        }
        try {
            return service.isChatMessageSelected(item, messageId);
        } catch (RuntimeException e) {
            // the case is closing: nothing shows selected
            LOGGER.debug("Selection of message {} of chat {} unavailable: {}", messageId, item, e.toString()); //$NON-NLS-1$
            return false;
        }
    }
}
