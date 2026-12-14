package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import iped.rcp.core.i18n.Messages;

/**
 * T208 (FR-020, rule (7) of the "UI somente SWT/JFace" subsection; user
 * decision DS-06(d) of 2026-12-08) — the label of View ▸ "Clear browser data
 * on exit" ({@code RcpMenu.ClearBrowserDataOnExit}, new) is in the six desktop
 * catalogs, not blank, translated (no catalog repeats another one) and shown as
 * read (no {@code MessageFormat} argument, no doubled apostrophe), with the
 * Brazilian Portuguese text of the task; and the static model has the item as
 * a check item right after "UI Scale..." in the View menu, run by the handler
 * of the item.
 */
class BrowserDataCatalogTest {

    private static final List<String> LOCALES = List.of("", "_pt_BR", "_de_DE", "_es_AR", "_fr_FR", "_it_IT");
    private static final String LABEL = "RcpMenu.ClearBrowserDataOnExit";

    /**
     * Element id of the item ({@code BrowserDataCleanupHandler.MENU_ITEM_ID};
     * the handler class needs the e4 model, which this harness does not have).
     */
    private static final String ITEM_ID = "iped.rcp.app.menuitem.clearbrowserdata";

    @Test
    void theLabelIsTranslatedInTheSixDesktopCatalogs() throws IOException {
        Path dir = findSourceFolder("iped-app/resources/localization");
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir"));
        Set<String> texts = new HashSet<>();
        for (String locale : LOCALES) {
            Properties catalog = load(dir.resolve("iped-desktop-messages" + locale + ".properties"));
            String value = catalog.getProperty(LABEL);
            assertNotNull(value, "missing in iped-desktop-messages" + locale + ": " + LABEL);
            assertFalse(value.isBlank(), locale + ": blank");
            assertFalse(value.contains("{0}"), locale + ": read without MessageFormat");
            assertFalse(value.contains("''"), locale + ": doubled apostrophe in a plain value");
            assertFalse(value.contains("&"), locale + ": no mnemonic in a label of the main menu");
            texts.add(value.trim().toLowerCase(java.util.Locale.ROOT));
        }
        assertEquals(LOCALES.size(), texts.size(), "every catalog has its own translation");
        assertEquals("Limpar dados do navegador ao sair",
                load(dir.resolve("iped-desktop-messages_pt_BR.properties")).getProperty(LABEL));
        assertFalse(Messages.getString(LABEL).startsWith("!"), "resolved by the RCP catalogs");
    }

    @Test
    void theModelHasTheCheckItemRightAfterUiScaleInTheViewMenu() throws Exception {
        Path model = findSourceFolder("iped-rcp/bundles/iped.rcp.app");
        assumeTrue(model != null, "application bundle not found from " + System.getProperty("user.dir"));
        Document document;
        try (InputStream in = Files.newInputStream(model.resolve("Application.e4xmi"))) {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            document = factory.newDocumentBuilder().parse(in);
        }
        Element view = byElementId(document, "iped.rcp.app.menu.view");
        assertNotNull(view, "the View menu");
        List<Element> items = new ArrayList<>();
        NodeList children = view.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child instanceof Element element && "children".equals(element.getTagName())) {
                items.add(element);
            }
        }
        int scale = -1;
        for (int i = 0; i < items.size(); i++) {
            if ("iped.rcp.app.menuitem.uiscale".equals(items.get(i).getAttribute("elementId"))) {
                scale = i;
            }
        }
        assertTrue(scale >= 0 && scale + 1 < items.size(), "UI Scale... and an item after it");
        Element item = items.get(scale + 1);
        assertEquals(ITEM_ID, item.getAttribute("elementId"));
        assertEquals("menu:DirectMenuItem", item.getAttribute("xsi:type"));
        assertEquals("Check", item.getAttribute("type"));
        assertEquals("bundleclass://iped.rcp.app/iped.rcp.app.settings.BrowserDataCleanupHandler",
                item.getAttribute("contributionURI"));
        assertFalse("true".equals(item.getAttribute("selected")), "off in the static model, as the default choice");
    }

    private static Element byElementId(Document document, String id) {
        NodeList all = document.getElementsByTagName("children");
        for (int i = 0; i < all.getLength(); i++) {
            Element element = (Element) all.item(i);
            if (id.equals(element.getAttribute("elementId"))) {
                return element;
            }
        }
        return null;
    }

    private static Properties load(Path file) throws IOException {
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        return properties;
    }

    /** Walks up from the working directory to the source tree (same as the dev-mode resolver). */
    private static Path findSourceFolder(String relative) {
        Path base = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (base != null) {
            Path dir = base.resolve(relative);
            if (Files.isDirectory(dir)) {
                return dir;
            }
            base = base.getParent();
        }
        return null;
    }
}
