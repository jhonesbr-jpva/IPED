package iped.rcp.views.report;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Collator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.ISchedulingRule;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.wizard.Wizard;
import org.eclipse.jface.wizard.WizardPage;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.DirectoryDialog;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Text;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IMultiBookmarks;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.ReportInfo;
import iped.rcp.core.bookmarks.BookmarkColors;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.export.ReportCommand;
import iped.rcp.core.export.ReportPropertySelection;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionClosedException;
import iped.rcp.core.session.SessionTempFiles;
import iped.rcp.views.SearchBarPart;
import iped.rcp.views.bookmarks.BookmarkIconRaster;
import iped.rcp.views.bookmarks.BookmarkIcons;
import iped.rcp.views.common.CheckBoxImages;
import iped.rcp.views.export.ExportPropertiesDialog;

/**
 * Report wizard (task T023, FR-015, parity {@code ReportDialog} +
 * {@code ReportInfoDialog}): selects bookmarks (with the per-bookmark
 * "thumbs only"/no-content flag), output and options, fills the case info
 * and spawns the SAME report generation pipeline as the current UI - a
 * plain-classpath child JVM running {@code iped.app.bootstrap.Bootstrap}
 * with {@code -Diped.ui.report} over a bookmark state snapshot ({@code
 * .iped} temp file), reading the engine from the case's own {@code lib/}
 * (self-contained case contract). The state and the command are the ones of
 * {@link ReportCommand}, which the parity harness runs too.
 *
 * <p>
 * The options page has the legacy "Properties" button (task T190, parity
 * inventory EX-03): "Choose Properties" of the report
 * ({@link ExportPropertiesDialog#forReport}, legacy
 * {@code ColumnsSelectReportUI}) over the file the report generation reads,
 * {@code ~/.iped/reportProps.dat} ({@link ReportPropertySelection}), saved on
 * OK in the legacy format.
 *
 * <p>
 * The bookmark table opens with the report mark of each bookmark in the case
 * and writes each click to the case (task T226, inventory EX-03; legacy
 * {@code ReportDialog}, {@code isInReport} when it lists and
 * {@code setInReport} + {@code saveState()} at each click), so the choice
 * stays for the next report and for the other UI. Without a case, "Finish"
 * runs nothing (and the menu item that opens the wizard is disabled).
 *
 * <p>
 * The bookmark table is the one of the legacy dialog (task T259, inventory
 * EX-03; {@code ReportDialog.java:147-229,264-268}): the bookmarks in the
 * order of the legacy collator, in three columns. The first one is the check
 * box of the report mark, whose header box marks or unmarks every bookmark,
 * each mark written to the case as a click writes it. The second one is the
 * bookmark with the icon of its color ({@link BookmarkIcons}, as the bookmark
 * tree and the bookmark manager show it). The third one is the "ThumbsOnly"
 * box (the box image of the applied-filters list, {@link CheckBoxImages}),
 * toggled by a click and by the space bar; Ctrl+Space toggles the report
 * mark of the selected bookmark. Each row keeps the name of its bookmark as
 * its data.
 *
 * <p>
 * Rule (task T123, FR-026/FR-031): the report command never carries
 * {@code -Djava.awt.headless}. The {@code Bootstrap} it runs forwards its JVM
 * arguments and system properties to the report JVM, whose progress window
 * and startup error dialog must see the display this desktop has (same rule
 * as {@code ProcessingLaunchService}).
 */
public class ReportWizard extends Wizard {

    /** SWTBot id of the "Properties" button of the options page (task T190). */
    public static final String PROPERTIES_BUTTON_WIDGET_ID = "iped.rcp.views.report.properties";

    /** SWTBot id of the bookmark table of the options page (task T226). */
    public static final String BOOKMARKS_TABLE_WIDGET_ID = "iped.rcp.views.report.bookmarks";

    /**
     * The columns of the bookmark table (task T259, legacy {@code ReportDialog}):
     * the check box of the report mark, whose header is the box that marks or
     * unmarks every bookmark; the bookmark with its icon; the "ThumbsOnly" box.
     */
    public static final int REPORT_COLUMN = 0;
    public static final int NAME_COLUMN = 1;
    public static final int THUMBS_ONLY_COLUMN = 2;

    /**
     * Data key of a row of the bookmark table: whether its bookmark goes into
     * the report with the thumbnails of its items only, a {@link Boolean}
     * (task T259; the {@code -nocontent} option of the report).
     */
    public static final String THUMBS_ONLY_KEY = "iped.rcp.views.report.thumbsOnly";

    /**
     * Family of the jobs that write the report marks of the bookmark table to
     * the case (tasks T226 and T259), for the tests that wait for them.
     */
    public static final Object IN_REPORT_WRITES_FAMILY = new Object();

    /** Width of the first column: its check box, and the box of its header. */
    private static final int REPORT_COLUMN_WIDTH = 34;

    /** At most as wide as the "ThumbsOnly" column of the legacy table ({@code ReportDialog.java:162}). */
    private static final int THUMBS_ONLY_MAX_WIDTH = 150;

    private static final Logger LOGGER = LoggerFactory.getLogger(ReportWizard.class);

    /**
     * The report marks the bookmark table writes run one at a time, in the
     * order of the clicks (task T226): the last click on a bookmark is the
     * mark the case keeps, as in the legacy dialog, which writes each click on
     * the event thread. The header box writes its marks in one of these jobs
     * too (task T259).
     */
    private static final ISchedulingRule IN_REPORT_WRITES = new ISchedulingRule() {

        @Override
        public boolean contains(ISchedulingRule rule) {
            return rule == this;
        }

        @Override
        public boolean isConflicting(ISchedulingRule rule) {
            return rule == this;
        }
    };

    private final ICaseSessionManager sessionManager;
    private final BookmarkService bookmarkService;

    private OptionsPage optionsPage;
    private CaseInfoPage caseInfoPage;

    public ReportWizard(ICaseSessionManager sessionManager, BookmarkService bookmarkService) {
        this.sessionManager = sessionManager;
        this.bookmarkService = bookmarkService;
        setWindowTitle(Messages.getString("ReportDialog.Title"));
        setNeedsProgressMonitor(true);
    }

    @Override
    public void addPages() {
        optionsPage = new OptionsPage();
        caseInfoPage = new CaseInfoPage();
        addPage(optionsPage);
        addPage(caseInfoPage);
    }

    /**
     * Without a case there is no report to generate (task T226): "Finish" is
     * disabled, as the menu item that opens the wizard is.
     */
    @Override
    public boolean canFinish() {
        return sessionManager.getSession() != null && super.canFinish();
    }

    @Override
    public boolean performFinish() {
        CaseSession session = sessionManager.getSession();
        if (session == null) {
            // the case was closed while the wizard was open: nothing runs, and
            // "Finish" shows it cannot (task T226)
            LOGGER.info("No case is open: the report is not generated"); //$NON-NLS-1$
            getContainer().updateButtons();
            return false;
        }
        String output = optionsPage.outputText.getText().trim();
        if (output.isEmpty()) {
            MessageDialog.openError(getShell(), Messages.getString("ReportDialog.ErrorTitle"),
                    Messages.getString("ReportDialog.OutputRequired"));
            return false;
        }
        try {
            launchReport(session, new File(output));
            return true;
        } catch (IOException e) {
            LOGGER.error("Error launching report generation", e);
            MessageDialog.openError(getShell(), Messages.getString("ReportDialog.ErrorTitle"),
                    Messages.getString("ReportDialog.ReportError"));
            return false;
        }
    }

    private void launchReport(CaseSession session, File output) throws IOException {
        IPEDMultiSource source = session.getSource();
        IMultiBookmarks bookmarks = source.getMultiBookmarks();

        // bookmark selection travels inside the state snapshot (legacy flow)
        Map<String, Boolean> inReport = new LinkedHashMap<>();
        Set<String> noContent = new LinkedHashSet<>();
        for (TableItem item : optionsPage.bookmarksTable.getItems()) {
            String name = nameOf(item);
            inReport.put(name, item.getChecked());
            if (isThumbsOnly(item)) {
                noContent.add(name);
            }
        }
        // T229: the two files the report process reads go to the session
        // folder, with the names of the legacy dialog, not to the temporary
        // folder the JVM started with (the one of the system without a
        // launcher of the fork); they go with the session folder
        File input = SessionTempFiles.createFile("report", ".iped").toFile(); //$NON-NLS-1$ //$NON-NLS-2$
        ReportCommand.writeState(bookmarks, inReport, input);

        File caseInfoFile = SessionTempFiles.createFile("iped-", ".report").toFile(); //$NON-NLS-1$ //$NON-NLS-2$
        ReportCommand.writeCaseInfo(caseInfoPage.toReportInfo(), caseInfoFile);

        File moduleDir = source.getAtomicSources().get(0).getModuleDir();
        List<String> cmd = ReportCommand.command(moduleDir, input,
                new ReportCommand.Options(output, caseInfoFile, optionsPage.keywordsText.getText(),
                        optionsPage.noAttachs.getSelection(), optionsPage.noLinkedItems.getSelection(),
                        optionsPage.append.getSelection(), noContent));

        LOGGER.info("Report command: {}", cmd);
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        Process process = pb.start();
        Display display = getShell().getDisplay();

        Job job = Job.create(Messages.getString("ReportDialog.Title"), (IProgressMonitor monitor) -> {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (!line.isBlank()) {
                        LOGGER.info(line);
                    }
                }
                int result = process.waitFor();
                display.asyncExec(() -> {
                    if (result == 0) {
                        MessageDialog.openInformation(null, Messages.getString("ReportDialog.Title"),
                                Messages.getString("ReportDialog.ReportFinished"));
                    } else {
                        MessageDialog.openError(null, Messages.getString("ReportDialog.ErrorTitle"),
                                Messages.getString("ReportDialog.ReportError"));
                    }
                });
                return Status.OK_STATUS;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Status.CANCEL_STATUS;
            } catch (IOException e) {
                LOGGER.error("Error monitoring report process", e);
                return Status.error(e.getMessage(), e);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    /** The bookmark of a row of the bookmark table: the row keeps its name as its data. */
    private static String nameOf(TableItem item) {
        return (String) item.getData();
    }

    /** Whether the "ThumbsOnly" box of a row of the bookmark table is checked (task T259). */
    private static boolean isThumbsOnly(TableItem item) {
        return Boolean.TRUE.equals(item.getData(THUMBS_ONLY_KEY));
    }

    /** Page 1: bookmarks to include, output folder and options. */
    private final class OptionsPage extends WizardPage {

        private Table bookmarksTable;
        private TableColumn reportColumn;
        private TableColumn nameColumn;
        private TableColumn thumbsOnlyColumn;
        /** The icons of the bookmarks listed (task T259), disposed with the table. */
        private BookmarkIcons icons;
        /** The boxes of the header of the first column and of the "ThumbsOnly" column (task T259). */
        private Image checkedBox;
        private Image uncheckedBox;
        /**
         * The state of the header box of the first column: unchecked when the
         * page opens and changed by its own clicks only, as the legacy
         * {@code selectAll} check box.
         */
        private boolean allInReport;
        private Text outputText;
        private Text keywordsText;
        private Button noAttachs;
        private Button noLinkedItems;
        private Button append;

        OptionsPage() {
            super("report-options");
            setTitle(Messages.getString("ReportDialog.Title"));
            setDescription(Messages.getString("ReportDialog.ChooseLabel"));
        }

        @Override
        public void createControl(Composite parent) {
            Composite content = new Composite(parent, SWT.NONE);
            content.setLayout(new GridLayout(3, false));

            createBookmarksTable(content);

            Label outputLabel = new Label(content, SWT.NONE);
            outputLabel.setText(Messages.getString("ReportDialog.Output"));
            outputText = new Text(content, SWT.BORDER);
            outputText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
            Button browseOutput = new Button(content, SWT.PUSH);
            browseOutput.setText("...");
            browseOutput.addListener(SWT.Selection, event -> {
                DirectoryDialog dialog = new DirectoryDialog(getShell(), SWT.SAVE);
                String dir = dialog.open();
                if (dir != null) {
                    outputText.setText(dir);
                }
            });

            Label keywordsLabel = new Label(content, SWT.NONE);
            keywordsLabel.setText(Messages.getString("ReportDialog.KeywordsFile"));
            keywordsText = new Text(content, SWT.BORDER);
            keywordsText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
            Button browseKeywords = new Button(content, SWT.PUSH);
            browseKeywords.setText("...");
            browseKeywords.addListener(SWT.Selection, event -> {
                FileDialog dialog = new FileDialog(getShell(), SWT.OPEN);
                String file = dialog.open();
                if (file != null) {
                    keywordsText.setText(file);
                }
            });

            noAttachs = new Button(content, SWT.CHECK);
            noAttachs.setText(Messages.getString("ReportDialog.NoAttachments"));
            noAttachs.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1));
            noLinkedItems = new Button(content, SWT.CHECK);
            noLinkedItems.setText(Messages.getString("ReportDialog.noLinkedItems"));
            noLinkedItems.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1));
            append = new Button(content, SWT.CHECK);
            append.setText(Messages.getString("ReportDialog.AddToReport"));
            append.setToolTipText(Messages.getString("ReportDialog.AppendWarning"));
            append.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1));

            // the properties of the report (T190): the legacy label, and its
            // button below it on the left (ReportDialog.java:95-100)
            Label propertiesLabel = new Label(content, SWT.NONE);
            propertiesLabel.setText(Messages.getString("ReportDialog.PropertiesLabel"));
            GridData propertiesLabelData = new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1);
            propertiesLabelData.verticalIndent = 10;
            propertiesLabel.setLayoutData(propertiesLabelData);
            Button properties = new Button(content, SWT.PUSH);
            properties.setText(Messages.getString("ReportDialog.PropertiesButton"));
            properties.setData(SearchBarPart.SWTBOT_KEY, PROPERTIES_BUTTON_WIDGET_ID);
            properties.setLayoutData(new GridData(SWT.LEFT, SWT.CENTER, false, false, 3, 1));
            properties.addListener(SWT.Selection, event -> chooseProperties());
            // the legacy dialog exists only with a case: without one the dialog would
            // list only the fields known without a case, and its OK would replace the
            // saved choice by them (review of wave 4 lane C, T190)
            properties.setEnabled(sessionManager.getSession() != null);

            setControl(content);
        }

        /**
         * The bookmark table of the legacy {@code ReportDialog} (tasks T226 and
         * T259; {@code ReportDialog.java:147-229}), in its three columns.
         * <ul>
         * <li>The bookmarks of the case, sorted by {@code Collator.getInstance()}
         * as the legacy list ({@code ReportDialog.java:150-151}) and the bookmark
         * tree (T110): the collator of the default locale of the JVM, which the
         * engine sets to English when it loads the configuration of a case
         * ({@code LocaleConfig}), in this UI as in the legacy one. For the
         * languages of the UI whose collation the JDK does not tailor (pt-BR,
         * en, de, it) it is the order of the collator of the UI language.</li>
         * <li>The check box of each row is its report mark in the case (task
         * T226): a click writes it, as the legacy {@code tableChanged}
         * ({@code ReportDialog.java:386-393}). The header of the first column is
         * the legacy box that marks or unmarks every row
         * ({@code ReportDialog.java:170-191,264-268}; {@link #setAllInReport}).</li>
         * <li>The bookmark with the icon of its color ({@code BookmarkIcon},
         * {@code ReportDialog.java:193-203}), without the column of counts the
         * table had before.</li>
         * <li>The "ThumbsOnly" box, unchecked when the page opens, toggled by a
         * click on its cell and by the space bar ({@link #onKeyDown}); it stays
         * in the wizard, as in the legacy dialog, and goes to the report as its
         * {@code -nocontent} option.</li>
         * </ul>
         * Without a case the table is empty. UI thread.
         */
        private void createBookmarksTable(Composite content) {
            bookmarksTable = new Table(content, SWT.CHECK | SWT.BORDER | SWT.FULL_SELECTION | SWT.V_SCROLL);
            bookmarksTable.setData(SearchBarPart.SWTBOT_KEY, BOOKMARKS_TABLE_WIDGET_ID);
            bookmarksTable.setHeaderVisible(true);
            GridData tableData = new GridData(SWT.FILL, SWT.FILL, true, true, 3, 1);
            tableData.heightHint = 240;
            bookmarksTable.setLayoutData(tableData);

            // the boxes have the size of the bookmark icons: on Windows the header
            // ends up drawing its image from the image list of the items, so a box
            // of another size would show the image of the same index in that list
            Display display = bookmarksTable.getDisplay();
            icons = new BookmarkIcons(display);
            checkedBox = new Image(display, CheckBoxImages.checked(BookmarkIconRaster.CANVAS));
            uncheckedBox = new Image(display, CheckBoxImages.unchecked(BookmarkIconRaster.CANVAS));
            bookmarksTable.addListener(SWT.Dispose, event -> {
                icons.dispose();
                checkedBox.dispose();
                uncheckedBox.dispose();
            });

            reportColumn = new TableColumn(bookmarksTable, SWT.LEFT);
            reportColumn.setImage(uncheckedBox);
            reportColumn.setResizable(false);
            reportColumn.addListener(SWT.Selection, event -> setAllInReport(!allInReport));
            nameColumn = new TableColumn(bookmarksTable, SWT.LEFT);
            nameColumn.setText(Messages.getString("ReportDialog.TableHeader1"));
            thumbsOnlyColumn = new TableColumn(bookmarksTable, SWT.LEFT);
            thumbsOnlyColumn.setText(Messages.getString("ReportDialog.TableHeader2"));
            bookmarksTable.addListener(SWT.Resize, event -> fitColumns());

            if (sessionManager.getSession() != null) {
                List<String> names = new ArrayList<>(bookmarkService.getBookmarkNames());
                names.sort(Collator.getInstance());
                RGB border = bookmarksTable.getForeground().getRGB();
                for (String name : names) {
                    TableItem item = new TableItem(bookmarksTable, SWT.NONE);
                    item.setData(name);
                    item.setText(NAME_COLUMN, name);
                    item.setImage(NAME_COLUMN,
                            icons.get(List.of(BookmarkColors.orDefault(bookmarkService.getColor(name))), border));
                    setThumbsOnly(item, false);
                    item.setChecked(bookmarkService.isInReport(name));
                }
            }
            bookmarksTable.addListener(SWT.Selection, event -> {
                if (event.detail == SWT.CHECK && event.item instanceof TableItem item) {
                    writeInReport(List.of(nameOf(item)), item.getChecked());
                }
            });
            bookmarksTable.addListener(SWT.MouseDown, event -> {
                if (event.button != 1) {
                    return;
                }
                // the whole cell, as the legacy check box editor fills its cell
                TableItem item = bookmarksTable.getItem(new Point(event.x, event.y));
                if (item != null && item.getBounds(THUMBS_ONLY_COLUMN).contains(event.x, event.y)) {
                    setThumbsOnly(item, !isThumbsOnly(item));
                }
            });
            bookmarksTable.addListener(SWT.KeyDown, this::onKeyDown);
            fitColumns();
        }

        /**
         * The space bar on the bookmark table (task T259): Space toggles the
         * "ThumbsOnly" box of the selected row, as a click on it; Ctrl+Space
         * (the primary modifier) toggles its report mark and writes it to the
         * case, as a click on its check box. The native toggle of the check box
         * of the row by the space bar never runs, so a key never toggles both
         * boxes. The legacy {@code JTable} selects the row on Space and toggles
         * either box with F2 and then Space on the lead cell.
         */
        private void onKeyDown(Event event) {
            if (event.character != ' ') {
                return;
            }
            event.doit = false;
            int index = bookmarksTable.getSelectionIndex();
            if (index < 0) {
                return;
            }
            TableItem item = bookmarksTable.getItem(index);
            if ((event.stateMask & SWT.MOD1) != 0) {
                item.setChecked(!item.getChecked());
                writeInReport(List.of(nameOf(item)), item.getChecked());
            } else {
                setThumbsOnly(item, !isThumbsOnly(item));
            }
        }

        /** Shows and keeps the "ThumbsOnly" box of a row (task T259). */
        private void setThumbsOnly(TableItem item, boolean thumbsOnly) {
            item.setData(THUMBS_ONLY_KEY, thumbsOnly);
            item.setImage(THUMBS_ONLY_COLUMN, thumbsOnly ? checkedBox : uncheckedBox);
        }

        /**
         * The header box of the first column (task T259; legacy
         * {@code ReportDialog.java:170-191,264-268}): its state toggles, every
         * row takes it and the mark of each bookmark is written to the case
         * through the path of a click, one bookmark after the other in one job,
         * as the legacy {@code selectAll} sets the value of each row and each
         * one is written with {@code setInReport} and {@code saveState}. Rows
         * whose mark does not change are written too, as there. UI thread.
         */
        private void setAllInReport(boolean inReport) {
            allInReport = inReport;
            reportColumn.setImage(inReport ? checkedBox : uncheckedBox);
            List<String> names = new ArrayList<>();
            for (TableItem item : bookmarksTable.getItems()) {
                item.setChecked(inReport);
                names.add(nameOf(item));
            }
            writeInReport(names, inReport);
        }

        /**
         * The widths of the columns (task T259): the first one as wide as its
         * check box and the box of its header, "ThumbsOnly" as wide as its
         * header (at most as wide as the legacy column), the bookmark the rest.
         */
        private void fitColumns() {
            if (bookmarksTable.isDisposed()) {
                return;
            }
            GC gc = new GC(bookmarksTable);
            int header;
            try {
                header = gc.textExtent(thumbsOnlyColumn.getText()).x;
            } finally {
                gc.dispose();
            }
            int thumbsOnlyWidth = Math.min(Math.max(header, BookmarkIconRaster.CANVAS) + 24, THUMBS_ONLY_MAX_WIDTH);
            reportColumn.setWidth(REPORT_COLUMN_WIDTH);
            thumbsOnlyColumn.setWidth(thumbsOnlyWidth);
            nameColumn.setWidth(
                    Math.max(bookmarksTable.getClientArea().width - REPORT_COLUMN_WIDTH - thumbsOnlyWidth, 120));
        }

        /**
         * Writes the report marks of bookmarks to the case (tasks T226 and T259,
         * inventory EX-03; legacy {@code ReportDialog.tableChanged},
         * {@code ReportDialog.java:386-393}): for each one, one save of the
         * bookmarks of the case and one {@code bookmarks/CHANGED}
         * ({@link BookmarkService#setInReport}), in one job, one click after
         * the other ({@link #IN_REPORT_WRITES}). The marks stay when the wizard
         * is cancelled, as in the legacy dialog. A case closed or switched
         * before a mark is written cancels the job, and the marks left are not
         * written; a failure stops it, as an exception stops the legacy loop of
         * the header box. UI thread.
         */
        private void writeInReport(List<String> names, boolean inReport) {
            if (names.isEmpty()) {
                return;
            }
            CaseSession session = sessionManager.getSession();
            if (session == null) {
                LOGGER.debug("No case open: the report marks of bookmarks {} are not written", names); //$NON-NLS-1$
                return;
            }
            Job job = new Job(Messages.getString("ReportDialog.Title")) { //$NON-NLS-1$

                @Override
                protected IStatus run(IProgressMonitor monitor) {
                    for (String name : names) {
                        try {
                            bookmarkService.setInReport(session, name, inReport);
                        } catch (SessionClosedException e) {
                            // the case was closed or switched before the mark was written
                            LOGGER.debug("The report mark of bookmark {} was not written: {}", name, //$NON-NLS-1$
                                    e.getMessage());
                            return Status.CANCEL_STATUS;
                        } catch (RuntimeException e) {
                            LOGGER.error("Could not write the report mark of bookmark {}", name, e); //$NON-NLS-1$
                            return Status.error(e.getMessage(), e);
                        }
                    }
                    return Status.OK_STATUS;
                }

                @Override
                public boolean belongsTo(Object family) {
                    return family == IN_REPORT_WRITES_FAMILY;
                }
            };
            job.setRule(IN_REPORT_WRITES);
            job.setSystem(true);
            job.schedule();
        }

        /**
         * "Properties" (legacy {@code ReportDialog.actionPerformed}, which opens
         * {@code ColumnsSelectReportUI}): "Choose Properties" over the file the
         * report generation reads, opened with the saved choice or the basic
         * properties of the report, and saved on OK, as the legacy dialog saves
         * it; closing the dialog keeps the file. The file is read again at each
         * opening, as the legacy dialog is created again. Without a case it does
         * nothing (the button is disabled then): the dialog lists the fields of
         * the case, and the legacy one exists only with a case.
         */
        private void chooseProperties() {
            CaseSession session = sessionManager.getSession();
            if (session == null) {
                LOGGER.debug("No case open: the report properties are not chosen"); //$NON-NLS-1$
                return;
            }
            File file = ReportPropertySelection.file();
            ExportPropertiesDialog dialog = ExportPropertiesDialog.forReport(getShell(),
                    FieldGroups.of(session.getSource()), ReportPropertySelection.initial(file),
                    ReportPropertySelection.REQUIRED);
            if (dialog.open() != Dialog.OK) {
                return;
            }
            try {
                ReportPropertySelection.save(file, dialog.selection());
                LOGGER.info("Saved the report properties to {}", file); //$NON-NLS-1$
            } catch (IOException e) {
                // the legacy dialog prints the error and closes: the report keeps the last saved choice
                LOGGER.warn("Could not save the report properties to {}", file, e); //$NON-NLS-1$
            }
        }
    }

    /** Page 2: case information (parity {@code ReportInfoDialog}). */
    private static final class CaseInfoPage extends WizardPage {

        private Text reportNumber;
        private Text reportDate;
        private Text reportTitle;
        private Text examiners;
        private Text caseNumber;
        private Text requestForm;
        private Text requestDate;
        private Text requester;
        private Text labCaseNumber;
        private Text labCaseDate;
        private Text evidenceDesc;

        CaseInfoPage() {
            super("report-case-info");
            setTitle(Messages.getString("ReportDialog.FillInfo"));
            setDescription(Messages.getString("ReportDialog.CaseInfo"));
        }

        @Override
        public void createControl(Composite parent) {
            Composite content = new Composite(parent, SWT.NONE);
            content.setLayout(new GridLayout(2, false));

            reportNumber = field(content, "ReportDialog.ReportNum");
            reportDate = field(content, "ReportDialog.ReportDate");
            reportTitle = field(content, "ReportDialog.ReportTitle");
            examiners = field(content, "ReportDialog.Examiner");
            caseNumber = field(content, "ReportDialog.Investigation");
            requestForm = field(content, "ReportDialog.Request");
            requestDate = field(content, "ReportDialog.RequestDate");
            requester = field(content, "ReportDialog.Requester");
            labCaseNumber = field(content, "ReportDialog.Record");
            labCaseDate = field(content, "ReportDialog.RecordDate");

            Label label = new Label(content, SWT.NONE);
            label.setText(Messages.getString("ReportDialog.Evidences"));
            label.setLayoutData(new GridData(SWT.LEFT, SWT.TOP, false, false));
            evidenceDesc = new Text(content, SWT.BORDER | SWT.MULTI | SWT.WRAP | SWT.V_SCROLL);
            GridData descData = new GridData(SWT.FILL, SWT.FILL, true, true);
            descData.heightHint = 80;
            evidenceDesc.setLayoutData(descData);

            setControl(content);
        }

        private Text field(Composite parent, String key) {
            Label label = new Label(parent, SWT.NONE);
            label.setText(Messages.getString(key));
            Text text = new Text(parent, SWT.BORDER);
            text.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
            return text;
        }

        ReportInfo toReportInfo() {
            ReportInfo info = new ReportInfo();
            info.reportNumber = reportNumber.getText().trim();
            info.reportDate = reportDate.getText().trim();
            info.reportTitle = reportTitle.getText().trim();
            info.fillExaminersFromText(examiners.getText().trim());
            info.caseNumber = caseNumber.getText().trim();
            info.requestForm = requestForm.getText().trim();
            info.requestDate = requestDate.getText().trim();
            info.requester = requester.getText().trim();
            info.labCaseNumber = labCaseNumber.getText().trim();
            info.labCaseDate = labCaseDate.getText().trim();
            info.fillEvidenceFromText(evidenceDesc.getText().trim());
            return info;
        }
    }
}
