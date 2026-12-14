package iped.rcp.core.items;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.engine.data.IPEDSource;

/**
 * T127 (inventory VW-21) — the help page of a case, chosen as the legacy
 * {@code FileProcessor} chose it for {@code docId < 0}
 * ({@code FileProcessor.java:97-114}): {@code <case>/iped/help/Help_<locale>.htm}
 * when it exists, else {@code <case>/iped/help/Help.htm}; the paths are the
 * ones of the legacy formula ({@code IPEDSource.MODULE_DIR + "/help/Help_" + locale + ".htm"}).
 * Without either page there is nothing to show (the legacy viewer then showed
 * nothing either).
 */
class CaseHelpTest {

    @Test
    void theLocalizedPageWinsAndTheDefaultPageIsTheFallback(@TempDir Path caseDir) throws IOException {
        Path help = Files.createDirectories(caseDir.resolve(IPEDSource.MODULE_DIR).resolve("help"));
        Files.writeString(help.resolve("Help.htm"), "<html><body>default</body></html>", StandardCharsets.UTF_8);
        Files.writeString(help.resolve("Help_pt-BR.htm"), "<html><body>pt</body></html>", StandardCharsets.UTF_8);
        File dir = caseDir.toFile();

        assertEquals(legacy(dir, "pt-BR"), CaseHelp.of(dir, "pt-BR"), "the page of the locale");
        assertEquals(new File(dir, IPEDSource.MODULE_DIR + "/help/Help.htm"), CaseHelp.of(dir, "de-DE"),
                "a locale without a page of its own: the default page");
        assertEquals(new File(dir, IPEDSource.MODULE_DIR + "/help/Help.htm"), CaseHelp.of(dir, null),
                "no locale set: the default page");
        assertEquals("text/html", CaseHelp.MEDIA_TYPE);
        assertEquals("Help", CaseHelp.NAME, "the name of the legacy help item");
    }

    @Test
    void withoutAPageThereIsNothingToShow(@TempDir Path caseDir) throws IOException {
        File dir = caseDir.toFile();
        assertNull(CaseHelp.of(dir, "pt-BR"), "a case without the help folder");
        Path help = Files.createDirectories(caseDir.resolve(IPEDSource.MODULE_DIR).resolve("help"));
        Files.writeString(help.resolve("Help_it-IT.htm"), "<html></html>", StandardCharsets.UTF_8);
        assertEquals(legacy(dir, "it-IT"), CaseHelp.of(dir, "it-IT"));
        assertNull(CaseHelp.of(dir, "fr-FR"), "only the page of another locale and no default page");
        assertNull(CaseHelp.of(null, "pt-BR"));
        assertNull(CaseHelp.of(null), "no session");
    }

    /** The page of the legacy formula ({@code FileProcessor.java:105-108}). */
    private static File legacy(File caseDir, String locale) {
        String helpPath = IPEDSource.MODULE_DIR + "/help/Help_" + locale + ".htm";
        return new File(caseDir, helpPath);
    }
}
