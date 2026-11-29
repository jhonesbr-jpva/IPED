package iped.rcp.casecreation;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;

import org.eclipse.e4.ui.di.AboutToShow;
import org.eclipse.e4.ui.model.application.MApplicationElement;
import org.eclipse.e4.ui.model.application.ui.menu.MDirectMenuItem;
import org.eclipse.e4.ui.model.application.ui.menu.MMenuElement;
import org.eclipse.e4.ui.model.application.ui.menu.MMenuSeparator;
import org.eclipse.e4.ui.workbench.modeling.EModelService;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.processing.RecentCase;

/**
 * Dynamic menu contribution behind File ▸ Recent Cases (feature 005, US2, T020,
 * contracts/case-menu-commands.contract.md). The {@code Application.e4xmi} menu
 * {@code iped.rcp.app.menu.recentcases} holds only this
 * {@code MDynamicMenuContribution}; every time the submenu opens, e4 removes
 * the items generated on the previous opening and calls {@link #aboutToShow},
 * which re-reads the store. Entries recorded meanwhile, by this or another
 * IPED instance, therefore appear without a restart.
 *
 * <p>
 * Generated items:
 * <ul>
 * <li>one {@link MDirectMenuItem} per available entry, newest first, labelled
 * {@code &1 <path>} (the multicase suffix is localized), with the full path as
 * tooltip and the path in {@link #PATH_KEY transient data}, handled by
 * {@code OpenRecentHandler};</li>
 * <li>without available entries: one disabled placeholder, which tells an
 * empty list apart from a list whose every entry is missing;</li>
 * <li>whenever the list holds entries, shown or hidden: a separator and "Clear
 * Recent Cases" ({@code ClearRecentCasesHandler}), so the paths on a drive or
 * share that is offline can be cleared too.</li>
 * </ul>
 * e4 persists generated items with the rest of the model but only removes the
 * ones it generated in the current session, so the lifecycle drops leftover
 * items of a restored {@code workbench.xmi} before the menu renders.
 */
public class RecentCasesMenu {

    /** Transient-data key holding the entry path on a generated item. */
    public static final String PATH_KEY = "iped.rcp.recentcases.path";

    /** Element id prefix of the generated items. */
    public static final String ITEM_ID_PREFIX = "iped.rcp.app.menu.recentcases.";

    /** Labels longer than this are shortened in the middle (full path in the tooltip). */
    static final int MAX_LABEL_CHARS = 100;

    private static final int LABEL_HEAD_CHARS = 30;
    private static final String ELLIPSIS = "...";

    private static final String OPEN_RECENT_URI = "bundleclass://iped.rcp.casecreation/iped.rcp.casecreation.handlers.OpenRecentHandler";
    private static final String CLEAR_URI = "bundleclass://iped.rcp.casecreation/iped.rcp.casecreation.handlers.ClearRecentCasesHandler";

    @AboutToShow
    public void aboutToShow(List<MMenuElement> items, EModelService modelService) {
        RecentCases.Listing listing = RecentCases.listForMenu();
        List<RecentCase> entries = listing.shown();
        if (entries.isEmpty()) {
            // no path in its transient data: OpenRecentHandler#canExecute
            // keeps it disabled (e4 recomputes the enablement on every show)
            String label = listing.stored().isEmpty() ? "RcpMenu.RecentCases.Empty"
                    : "RcpMenu.RecentCases.NoneAvailable";
            MDirectMenuItem empty = directItem(modelService, ITEM_ID_PREFIX + "empty", Messages.getString(label),
                    OPEN_RECENT_URI);
            empty.setEnabled(false);
            items.add(empty);
        }
        for (int i = 0; i < entries.size(); i++) {
            RecentCase entry = entries.get(i);
            MDirectMenuItem item = directItem(modelService, ITEM_ID_PREFIX + "item." + i, itemLabel(i, entry),
                    OPEN_RECENT_URI);
            item.setTooltip(entry.path().toString());
            item.getTransientData().put(PATH_KEY, entry.path().toString());
            items.add(item);
        }
        if (listing.stored().isEmpty()) {
            return;
        }
        // also when every entry is hidden: the list can be cleared while its drive is offline
        MMenuSeparator separator = modelService.createModelElement(MMenuSeparator.class);
        separator.setElementId(ITEM_ID_PREFIX + "separator");
        items.add(separator);
        items.add(directItem(modelService, ITEM_ID_PREFIX + "clear", Messages.getString("RcpMenu.RecentCases.Clear"),
                CLEAR_URI));
    }

    /** The entry path carried by a generated item, or null (placeholder, restored item). */
    public static Path pathOf(MApplicationElement item) {
        Object value = item == null ? null : item.getTransientData().get(PATH_KEY);
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Path.of(text);
            } catch (InvalidPathException e) {
                return null;
            }
        }
        return null;
    }

    /**
     * The visible text of an entry, without mnemonic: its path, shortened in
     * the middle beyond {@value #MAX_LABEL_CHARS} characters, plus the localized
     * multicase suffix.
     */
    public static String displayText(Path path, boolean multicase) {
        String shown = shorten(path.toString().replace('\t', ' '));
        return multicase ? Messages.getString("RcpMenu.RecentCases.Multicase", (Object) shown) : shown;
    }

    /** {@code &1 <text>} ... {@code 1&0 <text>}: position mnemonic plus escaped text. */
    static String itemLabel(int index, RecentCase entry) {
        int position = index + 1;
        String mnemonic = position < 10 ? "&" + position : position == 10 ? "1&0" : Integer.toString(position);
        // a literal '&' in a path would otherwise become a mnemonic marker
        return mnemonic + " " + displayText(entry.path(), entry.multicase()).replace("&", "&&");
    }

    static String shorten(String text) {
        if (text.length() <= MAX_LABEL_CHARS) {
            return text;
        }
        int tail = MAX_LABEL_CHARS - LABEL_HEAD_CHARS - ELLIPSIS.length();
        return text.substring(0, LABEL_HEAD_CHARS) + ELLIPSIS + text.substring(text.length() - tail);
    }

    private static MDirectMenuItem directItem(EModelService modelService, String elementId, String label,
            String contributionUri) {
        MDirectMenuItem item = modelService.createModelElement(MDirectMenuItem.class);
        item.setElementId(elementId);
        item.setLabel(label);
        item.setContributionURI(contributionUri);
        return item;
    }
}
