package iped.rcp.tests.parity;

import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;

import iped.app.ui.columns.ColumnsSelectUI;
import iped.engine.config.Configuration;
import iped.engine.task.HTMLReportTask;
import iped.engine.util.Util;
import iped.rcp.core.export.ReportPropertySelection;

/**
 * Child process of {@link ReportPropertiesParityTest} (task T190): runs the
 * legacy code that reads and writes the file of the properties of the HTML
 * report with {@code user.home} set to a folder of the test, so that the file
 * of the legacy, {@code HTMLReportTask.SELECTED_PROPERTIES_FILE}, is
 * {@code <home>/.iped/reportProps.dat} and never the file of the user. The
 * engine computes that file once, when {@code HTMLReportTask} is loaded: the
 * home is set first, and each mode runs in its own process.
 *
 * <p>
 * The class initializer of {@code HTMLReportTask} reads the locale of a loaded
 * engine configuration: the configuration of {@code <config folder>} (the
 * {@code iped} folder of a case, or an installation) is loaded first, without
 * the configurables of the processing ({@code loadAll} false: no engine
 * temporary folder, no security manager, nothing written).
 *
 * <p>
 * Usage: {@code <mode> <home> <config folder> [<names>]}, the names joined by
 * commas:
 * <ul>
 * <li>{@code read}: prints {@code FILE|<SELECTED_PROPERTIES_FILE>},
 * {@code RCP_FILE|<ReportPropertySelection.file()>} (this JVM has no property
 * replacing it), {@code BASIC|<basicReportProps, in order>}, then
 * {@code REPORT|<names>} with what the report generation reads
 * ({@code HTMLReportTask.loadReportSelectedProps}: the file, or the basic
 * properties without it) and {@code DIALOG|<names>} with what the legacy
 * dialog reads ({@code ColumnsSelectUI.loadSavedFields} of the file of
 * {@code ColumnsSelectReportUI}: empty without a file, and the dialog then
 * starts with the basic properties);</li>
 * <li>{@code write <names>}: writes the names as the legacy dialog saves them
 * on OK ({@code ColumnsSelectUI.saveSelectedProps}: a {@link TreeSet} through
 * {@link Util#writeObject}, into its {@code getPropertiesFile()}, which is
 * {@code SELECTED_PROPERTIES_FILE} for the report) and prints
 * {@code WRITTEN|<file>}.</li>
 * </ul>
 * Then {@value #DONE}.
 */
public final class LegacyReportProps {

    static final String DONE = "T190-LEGACY-DONE";

    private LegacyReportProps() {
    }

    public static void main(String[] args) throws Exception {
        // before the legacy classes are loaded: the engine reads the home once
        System.setProperty("user.home", args[1]);
        System.setProperty("java.awt.headless", "true");
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        Configuration.getInstance().loadConfigurables(new File(args[2]).getAbsolutePath(), false);
        switch (args[0]) {
            case "read" -> {
                out.println("FILE|" + HTMLReportTask.SELECTED_PROPERTIES_FILE.getAbsolutePath());
                out.println("RCP_FILE|" + ReportPropertySelection.file().getAbsolutePath());
                out.println("BASIC|" + String.join(",", HTMLReportTask.basicReportProps));
                out.println("REPORT|" + String.join(",", new ReportReading().read()));
                Set<String> dialog = ColumnsSelectUI.loadSavedFields(HTMLReportTask.SELECTED_PROPERTIES_FILE);
                out.println("DIALOG|" + String.join(",", new TreeSet<>(dialog)));
            }
            case "write" -> {
                TreeSet<String> names = new TreeSet<>(Arrays.asList(args[3].split(",")));
                File file = HTMLReportTask.SELECTED_PROPERTIES_FILE;
                Util.writeObject(names, file.getAbsolutePath());
                out.println("WRITTEN|" + file.getAbsolutePath());
            }
            default -> throw new IllegalArgumentException("Unknown mode: " + args[0]);
        }
        out.println(DONE);
    }

    /** Reads the choice as the report generation reads it in its {@code init}. */
    private static final class ReportReading extends HTMLReportTask {

        Set<String> read() throws Exception {
            return loadReportSelectedProps();
        }
    }
}
