package iped.rcp.core.export;

import java.io.File;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import iped.data.IMultiBookmarks;
import iped.engine.data.ReportInfo;

/**
 * The HTML report generation of the report wizard (tasks T023 and T190,
 * FR-015, parity inventory EX-03): the same pipeline as the legacy
 * {@code ReportDialog.generateReport}, a child JVM with the Java runtime and
 * the {@value #SEARCH_APP_JAR} of the case (self-contained case contract)
 * running {@value #BOOTSTRAP_MAIN} with {@code -D}{@value #UI_REPORT_SYS_PROP}
 * over a snapshot of the bookmark state ({@code .iped}) in which the bookmarks
 * of the report are marked. The report process reads the properties to show
 * from the file of {@link ReportPropertySelection}, in the home folder of its
 * user.
 *
 * <p>
 * Toolkit-free, so the parity harness runs the command the wizard runs. Rule
 * (task T123, FR-026/FR-031): the command never carries
 * {@code -Djava.awt.headless}. The {@code Bootstrap} it runs forwards its JVM
 * arguments and system properties to the report JVM, whose progress window and
 * startup error dialog must see the display this desktop has.
 */
public final class ReportCommand {

    /** The switch the legacy UI passes to the child JVM ({@code Bootstrap.UI_REPORT_SYS_PROP}). */
    public static final String UI_REPORT_SYS_PROP = "iped.ui.report"; //$NON-NLS-1$

    /** The main class of the child JVM. */
    public static final String BOOTSTRAP_MAIN = "iped.app.bootstrap.Bootstrap"; //$NON-NLS-1$

    /** The class path of the child JVM, relative to the module folder of the first case. */
    public static final String SEARCH_APP_JAR = "lib/iped-search-app.jar"; //$NON-NLS-1$

    /** {@code CmdLineArgsImpl.noLinkedItemsOption}. */
    public static final String NO_LINKED_ITEMS_OPTION = "--nolinkeditems"; //$NON-NLS-1$

    private ReportCommand() {
    }

    /**
     * The options of the report, as the wizard collects them.
     *
     * @param output        the folder of the report
     * @param caseInfo      the file of the case information
     *                      ({@link ReportCommand#writeCaseInfo})
     * @param keywords      the file of the keywords, or blank for none
     * @param noAttachments do not export the attachments of PST/OST e-mails
     * @param noLinkedItems do not export the items linked to chats
     * @param append        add to an existing report
     * @param noContent     the bookmarks whose contents are not exported (only
     *                      thumbnails and properties), in the order given
     */
    public record Options(File output, File caseInfo, String keywords, boolean noAttachments,
            boolean noLinkedItems, boolean append, Collection<String> noContent) {

        public Options {
            noContent = List.copyOf(noContent);
        }
    }

    /**
     * Writes the bookmark state the report reads: marks each bookmark of
     * {@code inReport} as in the report or not
     * ({@link IMultiBookmarks#setInReport}) and saves the whole state to
     * {@code target} ({@link IMultiBookmarks#saveState(File)}), as the legacy
     * dialog does with its temporary {@code .iped} file. The bookmark file of
     * the case is not written.
     */
    public static void writeState(IMultiBookmarks bookmarks, Map<String, Boolean> inReport, File target)
            throws IOException {
        for (Map.Entry<String, Boolean> entry : inReport.entrySet()) {
            bookmarks.setInReport(entry.getKey(), Boolean.TRUE.equals(entry.getValue()));
        }
        bookmarks.saveState(target);
    }

    /**
     * Writes the case information the report reads ({@code -asap}) to
     * {@code target}, as {@code ReportInfo.writeReportInfoFile} writes it to a
     * temporary file of its own (the serialized object, which the report
     * process reads with {@code ReportInfo.readReportInfoFile}): the wizard
     * gives a file of the session folder (task T229), where the engine method
     * would write into the {@code java.io.tmpdir} the JVM started with.
     */
    public static void writeCaseInfo(ReportInfo info, File target) throws IOException {
        try (OutputStream file = Files.newOutputStream(target.toPath());
                ObjectOutputStream out = new ObjectOutputStream(file)) {
            out.writeObject(info);
        }
    }

    /**
     * The command of the report JVM, in the order of the legacy
     * {@code ReportDialog.generateReport}.
     *
     * @param moduleDir the module folder ({@code iped}) of the first case
     * @param state     the bookmark state of {@link #writeState}
     */
    public static List<String> command(File moduleDir, File state, Options options) {
        List<String> command = new ArrayList<>(Arrays.asList(javaBin(moduleDir), "-cp", //$NON-NLS-1$
                new File(moduleDir, SEARCH_APP_JAR).getAbsolutePath(), "-D" + UI_REPORT_SYS_PROP, BOOTSTRAP_MAIN, //$NON-NLS-1$
                "-d", state.getAbsolutePath(), "-o", options.output().getAbsolutePath())); //$NON-NLS-1$ //$NON-NLS-2$
        command.addAll(Arrays.asList("-asap", options.caseInfo().getAbsolutePath())); //$NON-NLS-1$
        String keywords = options.keywords() == null ? "" : options.keywords().trim(); //$NON-NLS-1$
        if (!keywords.isEmpty()) {
            command.addAll(Arrays.asList("-l", keywords)); //$NON-NLS-1$
        }
        if (options.noAttachments()) {
            command.add("--nopstattachs"); //$NON-NLS-1$
        }
        if (options.noLinkedItems()) {
            command.add(NO_LINKED_ITEMS_OPTION);
        }
        if (options.append()) {
            command.add("--append"); //$NON-NLS-1$
        }
        for (String label : options.noContent()) {
            command.add("-nocontent"); //$NON-NLS-1$
            command.add(label);
        }
        return command;
    }

    /**
     * The Java runtime of the report (legacy {@code ReportDialog}): the one of
     * the case on Windows, {@code java} of the path elsewhere.
     */
    static String javaBin(File moduleDir) {
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            return new File(moduleDir, "jre\\bin\\java.exe").getAbsolutePath(); //$NON-NLS-1$
        }
        return "java"; //$NON-NLS-1$
    }
}
