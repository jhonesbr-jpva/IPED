package iped.rcp.tests.parity;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

import iped.app.bootstrap.Bootstrap;
import iped.app.processing.CmdLineArgsImpl;

/**
 * The command of the legacy report generation, {@code ReportDialog.generateReport}
 * of the Swing UI ({@code ReportDialog.java:296-332}), whose dialog cannot run
 * headless: the same construction, with the checks and the text fields of the
 * dialog as arguments, run from the {@code lib} folder of the case (the UI of
 * a case, {@code IPED-SearchApp}). The oracle of the report generation of the
 * RCP (tasks T023 and T190: {@code ReportCommandTest} and the report legs of
 * {@link ExportParityTest}).
 */
public final class LegacyReportCommand {

    private LegacyReportCommand() {
    }

    /**
     * @param moduleDir     the {@code iped} folder of the case
     * @param input         the bookmark state of the report ({@code .iped})
     * @param outputFolder  the folder of the report (its text field)
     * @param caseInfoFile  the file of the case information
     * @param keywordsText  the text field of the keywords file
     * @param noAttachs     "do not export the e-mail attachments"
     * @param noLinkedItems "do not export the items linked to chats"
     * @param append        "add to the report"
     * @param noContent     the bookmarks checked "thumbnails only"
     */
    public static List<String> of(File moduleDir, File input, File outputFolder, File caseInfoFile,
            String keywordsText, boolean noAttachs, boolean noLinkedItems, boolean append,
            Collection<String> noContent) {
        String classpath = moduleDir.getAbsolutePath() + File.separator + "lib" + File.separator
                + "iped-search-app.jar"; //$NON-NLS-1$ //$NON-NLS-2$
        String javaBin = "java"; //$NON-NLS-1$
        if (System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows")) { //$NON-NLS-1$ //$NON-NLS-2$
            javaBin = new File(moduleDir, "jre\\bin\\java.exe").getAbsolutePath(); //$NON-NLS-1$
        }
        String caseInfo = caseInfoFile.getAbsolutePath();
        String keywords = keywordsText.trim();
        String output = outputFolder.getAbsolutePath();
        List<String> cmd = new ArrayList<>();
        cmd.addAll(Arrays.asList(javaBin, "-cp", classpath, "-D" + Bootstrap.UI_REPORT_SYS_PROP, //$NON-NLS-1$ //$NON-NLS-2$
                Bootstrap.class.getCanonicalName(), "-d", input.getAbsolutePath(), "-o", output)); //$NON-NLS-1$ //$NON-NLS-2$
        if (!caseInfo.isEmpty()) {
            cmd.addAll(Arrays.asList("-asap", caseInfo)); //$NON-NLS-1$
        }
        if (!keywords.isEmpty()) {
            cmd.addAll(Arrays.asList("-l", keywords)); //$NON-NLS-1$
        }
        if (noAttachs) {
            cmd.add("--nopstattachs"); //$NON-NLS-1$
        }
        if (noLinkedItems) {
            cmd.add(CmdLineArgsImpl.noLinkedItemsOption);
        }
        if (append) {
            cmd.add("--append"); //$NON-NLS-1$
        }
        for (String label : noContent) {
            cmd.add("-nocontent"); //$NON-NLS-1$
            cmd.add(label);
        }
        return cmd;
    }
}
