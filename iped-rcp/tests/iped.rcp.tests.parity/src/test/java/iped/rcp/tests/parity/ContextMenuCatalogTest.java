package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.MessageFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

import org.junit.jupiter.api.Test;

/**
 * T170 (inventory GA-06 and TB-09, Principle III) — the "check highlighted
 * items" and "uncheck highlighted items" items of the context menu of the
 * results views reuse the legacy keys of {@code MenuClass}, and show the key
 * that acts the same, Space, as the legacy items show their accelerator
 * ({@code KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0)}). Swing writes the key
 * with the localized AWT key name ({@code KeyEvent.getKeyText}); the new key
 * {@code RcpKey.Space} holds the same names, so each catalog must have them,
 * translated, and they must render without a doubled apostrophe or a
 * placeholder.
 *
 * <p>
 * T153 (TB-09 and BM-06): the items of "advanced check" show Ctrl or Alt plus a
 * letter, as Swing writes the modifiers ({@code KeyEvent.getKeyModifiersText}:
 * "Strg" in German, "Ctrl" in the other locales, "Alt" in all), held by the new
 * keys {@code RcpKey.Ctrl} and {@code RcpKey.Alt}; the legacy texts of the new
 * items render, formatted as the legacy formats them, without a doubled
 * apostrophe or a placeholder ({@code d''origine} of the Italian catalog).
 * The same holds for the texts of the items of the second step (filters,
 * columns, keywords, history, layout, viewer image, parent and chat) and of
 * their dialogs and messages, but for a key the French catalog lacks by a
 * defect of its own ({@link #LEGACY_GAPS}).
 *
 * <p>
 * T152 (EX-01, EX-02 and EX-07..EX-09): the same for the legacy texts of the
 * exports, which every catalog has.
 */
class ContextMenuCatalogTest {

    private static final String BUNDLE = "iped-desktop-messages";
    private static final List<String> LOCALES = List.of("pt_BR", "de_DE", "es_AR", "fr_FR", "it_IT");
    private static final List<String> KEYS = List.of("MenuClass.CheckHighlighted", "MenuClass.UnCheckHighlighted",
            "RcpKey.Space");

    /**
     * The name of the Space key that Swing shows in each locale (the AWT key
     * names of the JDK, {@code sun.awt.resources.awt*}).
     */
    private static final Map<String, String> SPACE = Map.of("en", "Space", "pt_BR", "Espaço", "de_DE", "Leertaste",
            "es_AR", "Espacio", "fr_FR", "Espace", "it_IT", "Barra spaziatrice");

    /** The names of the Ctrl modifier that Swing shows in each locale (AWT.control of the JDK). */
    private static final Map<String, String> CTRL = Map.of("en", "Ctrl", "pt_BR", "Ctrl", "de_DE", "Strg", "es_AR",
            "Ctrl", "fr_FR", "Ctrl", "it_IT", "Ctrl");

    /** The legacy texts of the items T153 adds to the menu and of their dialogs and messages. */
    private static final List<String> T153_KEYS = List.of("MenuClass.CheckAdvanced",
            "MenuClass.CheckHighlightedAndSubItems", "MenuClass.UncheckHighlightedAndSubItems",
            "MenuClass.CheckHighlightedAndParent", "MenuClass.UncheckHighlightedAndParent",
            "MenuClass.CheckHighlightedAndReferences", "MenuClass.UncheckHighlightedAndReferences",
            "MenuClass.CheckHighlightedAndReferencedBy", "MenuClass.UncheckHighlightedAndReferencedBy",
            "MenuClass.LoadBookmarks", "MenuClass.SaveBookmarks", "BookmarksManager.Dataset",
            "BookmarksManager.Highlighted", "BookmarksManager.Checked", "BookmarksManager.AddDuplicates",
            "BookmarksManager.AlertNoCheckedtems", "BookmarksManager.AlertNoHighlightedItems",
            "BookmarksManager.SearchingDuplicates", "BookmarksController.LoadSuccess",
            "BookmarksController.LoadSuccess.Title", "BookmarksController.LoadError",
            "BookmarksController.LoadError.Title", "BookmarksController.SaveSuccess",
            "BookmarksController.SaveSuccess.Title", "BookmarksController.SaveError",
            "BookmarksController.SaveError.Title", "SearchStateFilter.BookmarksFile",
            // step 2 of T153: columns, keywords, history, layout, viewer image, navigation
            "MenuClass.ManageFilters", "MenuClass.ManageColumns", "MenuClass.ManageVisibleCols",
            "MenuClass.PinFirstCols", "MenuListener.PinFirstCols", "MenuClass.LoadLastColLayout",
            "MenuClass.SaveColLayout", "MenuClass.ResetColLayout", "MenuClass.ImportKeywords",
            "MenuListener.CheckAddKeywordsAsSingleBookmark", "MenuListener.CheckAddKeywordsAsMultipleBookmarks",
            "KeywordListImporter.BookmarkPrefix", "KeywordListImporter.SyntaxError", "KeywordListImporter.Msg.1",
            "KeywordListImporter.Msg.2", "MenuClass.ClearSearches", "MenuClass.LayoutAppearance",
            "MenuClass.ResetLayout", "MenuClass.IconSize", "CategoryTreeModel.RootName", "App.Gallery",
            "MenuListener.TableAndOthers", "MenuClass.CopyViewerImage", "MenuClass.GoToParent",
            "MenuClass.GoToChat", "MenuListener.ChatNotFound",
            // the T153 step of wave 4: the timeline view item (TB-08)
            "App.ToggleTimelineView");

    /**
     * The legacy texts of the exports of T152 (inventory EX-01, EX-02 and
     * EX-07..EX-09): the items of the results menu and of the evidence tree
     * menu, the warning of the tree export, the progress notes, the error and
     * overwrite messages, the MD5 window, the properties dialog and the CSV
     * format (delimiter, date pattern and the bookmark column).
     */
    private static final List<String> T152_KEYS = List.of("MenuClass.ExportItens", "MenuClass.ExportHighlighted",
            "MenuClass.ExportChecked", "MenuClass.ExportCheckedToZip", "MenuClass.ExportTree",
            "MenuClass.ExportTree.Checked", "MenuClass.ExportTreeToZip.Checked", "MenuClass.ExportProps.Highlighed",
            "MenuClass.ExportProps.Checked", "MenuClass.ExportIndexedWords", "MenuListener.ExportTree.Warn",
            "ExportFiles.Copying", "ExportFiles.of", "ExportFilesToZip.Copying", "ExportFilesToZip.from",
            "ExportFileTree.Copied", "ExportFileTree.from", "ExportFileTree.ExportError",
            "ExportIndexedTerms.Exported", "ExportIndexedTerms.ofWords", "CopyProperties.Copying",
            "CopyProperties.from", "CopyProperties.CSVDateFormat", "CopyProperties.CSVDelimiter",
            "ExportToZIP.DefaultName", "ExportToZIP.DefaultPath", "ExportToZIP.FileAlreadyExistsMessageText",
            "ExportToZIP.FileAlreadyExistsMessageTitle", "HashDialog.MD5Title", "ReportDialog.PropertiesDialogTitle",
            "ColumnsManager.ShowCols", "ColumnsManager.Filter", "ColumnsManager.ToggleSelectAll",
            "ColumnsManager.SelectVisible", "ResultTableModel.bookmark");

    /**
     * Keys that a legacy catalog lacks by a defect of the catalog itself, by
     * locale, each with the key whose value swallows it. Both UIs show them
     * alike: the parent chain of the bundle gives the English text. In the
     * French catalog, the line of {@code KeywordListImporter.Msg.2} ends with a
     * backslash, which continues the value on the next line, so the key
     * {@code KeywordListImporter.SyntaxError} becomes the end of that value
     * (finding of T153; the catalog line is upstream, FR-028). The test fails
     * when the catalog is fixed, so that the entry is dropped.
     */
    private static final Map<String, Map<String, String>> LEGACY_GAPS = Map.of("fr_FR",
            Map.of("KeywordListImporter.SyntaxError", "KeywordListImporter.Msg.2"));

    @Test
    void advancedCheckKeysAndBookmarkFileTextsInAllCatalogs() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir"));
        Properties english = load(dir.resolve(BUNDLE + ".properties"));
        for (String locale : List.of("en", "pt_BR", "de_DE", "es_AR", "fr_FR", "it_IT")) {
            Properties catalog = load(dir.resolve(BUNDLE + ("en".equals(locale) ? "" : "_" + locale) + ".properties"));
            assertEquals(CTRL.get(locale), catalog.getProperty("RcpKey.Ctrl"), "the Swing name of Ctrl in " + locale);
            assertEquals("Alt", catalog.getProperty("RcpKey.Alt"), "the Swing name of Alt in " + locale);
            Map<String, String> gaps = LEGACY_GAPS.getOrDefault(locale, Map.of());
            for (String key : T153_KEYS) {
                String swallowedBy = gaps.get(key);
                if (swallowedBy == null) {
                    checkFormat(locale, key, catalog.getProperty(key));
                    continue;
                }
                assertNull(catalog.getProperty(key),
                        "the catalog of " + locale + " has " + key + " now: drop it from LEGACY_GAPS");
                assertTrue(catalog.getProperty(swallowedBy).contains(key + "="),
                        locale + ": " + swallowedBy + " = " + catalog.getProperty(swallowedBy));
                // the text both UIs show, from the root catalog
                checkFormat("en", key, english.getProperty(key));
            }
        }
    }

    /**
     * T152: the texts of the exports render in every catalog, formatted as the
     * legacy formats them (the French and Italian catalogs escape their
     * apostrophes, {@code l''arborescence}); the date pattern of the CSV is a
     * valid pattern once formatted.
     */
    @Test
    void exportTextsInAllCatalogs() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir"));
        for (String locale : List.of("en", "pt_BR", "de_DE", "es_AR", "fr_FR", "it_IT")) {
            Properties catalog = load(dir.resolve(BUNDLE + ("en".equals(locale) ? "" : "_" + locale) + ".properties"));
            for (String key : T152_KEYS) {
                checkFormat(locale, key, catalog.getProperty(key));
            }
            String pattern = new MessageFormat(catalog.getProperty("CopyProperties.CSVDateFormat"), Locale.ROOT)
                    .format(new Object[0]);
            assertFalse(new java.text.SimpleDateFormat(pattern).format(new java.util.Date(0)).isBlank(),
                    locale + ": the CSV date pattern " + pattern);
        }
    }

    /**
     * Review of T153 (BU-06): the message of a keyword list that cannot be
     * read, a new RCP key (the legacy importer showed nothing), is translated
     * in every catalog and renders the path it is given, without a doubled
     * apostrophe ({@code l''elenco} of the Italian catalog) or a placeholder
     * left over.
     */
    @Test
    void keywordListReadErrorInAllCatalogs() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir"));
        String key = "KeywordImport.error.unreadableList";
        String path = "C:\\lists\\keywords.txt";
        Properties english = load(dir.resolve(BUNDLE + ".properties"));
        for (String locale : List.of("en", "pt_BR", "de_DE", "es_AR", "fr_FR", "it_IT")) {
            Properties catalog = load(dir.resolve(BUNDLE + ("en".equals(locale) ? "" : "_" + locale) + ".properties"));
            String value = catalog.getProperty(key);
            assertNotNull(value, "missing in " + locale + ": " + key);
            String rendered = new MessageFormat(value, Locale.ROOT).format(new Object[] { path });
            assertTrue(rendered.endsWith("\n" + path), locale + ": " + rendered);
            assertFalse(rendered.contains("''"), locale + ": " + key + " shows a doubled apostrophe: " + rendered);
            assertFalse(rendered.contains("{"), locale + ": " + key + " leaves a placeholder: " + rendered);
            if (!"en".equals(locale)) {
                assertFalse(value.equals(english.getProperty(key)), locale + " keeps the English text of " + key);
            }
        }
    }

    @Test
    void menuKeysAreTranslatedAndFormatSafeInAllCatalogs() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir"));

        Properties english = load(dir.resolve(BUNDLE + ".properties"));
        for (String key : KEYS) {
            checkFormat("en", key, english.getProperty(key));
        }
        assertEquals(SPACE.get("en"), english.getProperty("RcpKey.Space"));
        for (String locale : LOCALES) {
            Properties catalog = load(dir.resolve(BUNDLE + "_" + locale + ".properties"));
            for (String key : KEYS) {
                String value = catalog.getProperty(key);
                checkFormat(locale, key, value);
                assertFalse(value.trim().equalsIgnoreCase(english.getProperty(key).trim()),
                        locale + " keeps the English text of " + key + ": " + value);
            }
            assertEquals(SPACE.get(locale), catalog.getProperty("RcpKey.Space"),
                    "the Swing name of Space in " + locale);
        }
    }

    private static void checkFormat(String locale, String key, String value) {
        assertNotNull(value, "missing in " + locale + ": " + key);
        String rendered = new MessageFormat(value, Locale.ROOT).format(new Object[0]);
        assertFalse(rendered.isBlank(), locale + ": " + key + " renders empty");
        assertFalse(rendered.contains("''"), locale + ": " + key + " shows a doubled apostrophe: " + rendered);
        assertFalse(rendered.contains("{"), locale + ": " + key + " leaves a placeholder: " + rendered);
        assertFalse(value.contains("\t"), locale + ": " + key + " has a tab, which a menu item reads as its key");
    }

    private static Properties load(Path file) throws IOException {
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        return properties;
    }

    /** Walks up from the working directory to the source tree (same as the dev-mode resolver). */
    private static Path findLocalizationDir() {
        Path base = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (base != null) {
            Path dir = base.resolve("iped-app/resources/localization");
            if (Files.isDirectory(dir)) {
                return dir;
            }
            base = base.getParent();
        }
        return null;
    }
}
