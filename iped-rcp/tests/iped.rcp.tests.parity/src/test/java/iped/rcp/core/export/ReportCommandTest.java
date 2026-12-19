package iped.rcp.core.export;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.app.bootstrap.Bootstrap;
import iped.app.processing.CmdLineArgsImpl;
import iped.data.IMultiBookmarks;
import iped.engine.data.ReportInfo;
import iped.rcp.tests.parity.LegacyReportCommand;

/**
 * The report generation the RCP wizard runs (tasks T023 and T190, parity
 * inventory EX-03): {@link ReportCommand} builds the command of the legacy
 * {@code ReportDialog.generateReport} for the same options, with the switch,
 * the main class and the option of the legacy, and marks the bookmarks of the
 * report in the state before saving it to the file of the report. The legacy
 * command is {@link LegacyReportCommand}.
 */
class ReportCommandTest {

    @TempDir
    Path tmp;

    @Test
    void theConstantsAreTheOnesOfTheLegacy() {
        assertEquals(Bootstrap.UI_REPORT_SYS_PROP, ReportCommand.UI_REPORT_SYS_PROP);
        assertEquals(Bootstrap.class.getCanonicalName(), ReportCommand.BOOTSTRAP_MAIN);
        assertEquals(CmdLineArgsImpl.noLinkedItemsOption, ReportCommand.NO_LINKED_ITEMS_OPTION);
    }

    @Test
    void theCommandIsTheOneOfTheLegacyDialog() {
        File moduleDir = tmp.resolve("case").resolve("iped").toFile();
        File state = tmp.resolve("report1.iped").toFile();
        File output = tmp.resolve("out").toFile();
        File info = tmp.resolve("iped-1.report").toFile();

        // the default options of both dialogs
        assertEquals(LegacyReportCommand.of(moduleDir, state, output, info, "", false, false, false, Set.of()),
                ReportCommand.command(moduleDir, state,
                        new ReportCommand.Options(output, info, "", false, false, false, List.of())));
        // every option, the keywords trimmed as the legacy trims its text field
        Set<String> noContent = new LinkedHashSet<>(List.of("Imagens", "Conversas WhatsApp"));
        assertEquals(
                LegacyReportCommand.of(moduleDir, state, output, info, " C:/kw/palavras.txt ", true, true, true,
                        noContent),
                ReportCommand.command(moduleDir, state, new ReportCommand.Options(output, info,
                        " C:/kw/palavras.txt ", true, true, true, noContent)));
        // no keyword file
        assertEquals(LegacyReportCommand.of(moduleDir, state, output, info, "", false, true, false, Set.of()),
                ReportCommand.command(moduleDir, state,
                        new ReportCommand.Options(output, info, null, false, true, false, List.of())));
    }

    @Test
    void theStateMarksTheBookmarksOfTheReportBeforeItIsSaved() throws Exception {
        List<String> calls = new ArrayList<>();
        IMultiBookmarks bookmarks = (IMultiBookmarks) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] { IMultiBookmarks.class }, (proxy, method, args) -> {
                    calls.add(method.getName() + (args == null ? "" : Arrays.toString(args)));
                    return null;
                });
        Map<String, Boolean> inReport = new LinkedHashMap<>();
        inReport.put("Relevantes", true);
        inReport.put("Imagens", false);
        File state = tmp.resolve("report.iped").toFile();
        ReportCommand.writeState(bookmarks, inReport, state);
        assertEquals(List.of("setInReport[Relevantes, true]", "setInReport[Imagens, false]",
                "saveState[" + state + "]"), calls);
    }

    /**
     * T229: the case information the wizard writes into the session folder is
     * the file of {@code ReportInfo.writeReportInfoFile}: the report process
     * reads it back with {@code ReportInfo.readReportInfoFile}, with the same
     * values and the same bytes as the engine writes into its own temporary
     * file.
     */
    @Test
    void theCaseInformationIsTheFileOfTheEngine() throws Exception {
        ReportInfo info = new ReportInfo();
        info.reportNumber = "123/2026";
        info.reportTitle = "Laudo de Perícia Criminal";
        info.caseNumber = "IPL 42";
        info.examiners.add("Perita Ana");
        info.examinersID.add("7");
        File file = tmp.resolve("iped-1.report").toFile();
        ReportCommand.writeCaseInfo(info, file);

        ReportInfo read = ReportInfo.readReportInfoFile(file);
        assertEquals(info.reportNumber, read.reportNumber);
        assertEquals(info.reportTitle, read.reportTitle);
        assertEquals(info.caseNumber, read.caseNumber);
        assertEquals(info.examiners, read.examiners);
        assertEquals(info.examinersID, read.examinersID);
        File engine = info.writeReportInfoFile();
        try {
            assertArrayEquals(Files.readAllBytes(engine.toPath()), Files.readAllBytes(file.toPath()));
        } finally {
            Files.delete(engine.toPath());
        }
    }
}
