package iped.rcp.specialized.timeline;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.ScrolledComposite;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.DateTime;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.timeline.PeriodMath;
import iped.rcp.core.timeline.TimelineState.Interval;

/**
 * The dialog of the intervals of the time chart (task T141; inventory TL-11;
 * user decision DS-07): one line per interval — its number, the date and the
 * time of its start and of its end, and a button that deletes it — and a
 * button that adds one, as the legacy {@code IntervalDefinitionDialog}
 * ({@code IntervalDefinitionDialog.java:60,73-114,152-207,232-313,315-394}),
 * modal, with native widgets (AN-03): the dates in the native date picker
 * ({@link DateTime}), the times in a text of the time pattern of the catalogs
 * ({@code IntervalDefinitionDialog.hourFormat}). An edit applies with Enter or
 * when the field loses the focus; an invalid entry flashes red, and Esc puts
 * the text back.
 *
 * <p>
 * The dates and times are read and shown in the time zone of the chart
 * (correction (a) of DS-07, DV-100; the legacy formatters use the zone of the
 * JVM). Editing a date keeps the time of day (correction (f), DV-102; the
 * legacy reads the 12-hour {@code Calendar.HOUR} and loses 12 hours in the
 * afternoon). A date out of the range of the native picker — the end
 * {@link Long#MAX_VALUE} of "after a date", the year 292278994, or any date
 * before 1752 — is a text in {@code dd/MM/yyyy} in every language
 * ({@link TimelineFormats#DIALOG_DATE_PATTERN}, task T269), shown, read and put
 * back on Esc in it, as the legacy {@code JDateChooser} shows and reads every
 * date ({@code IntervalDefinitionDialog.java:245,254}), validated, its year
 * without a sign; the pattern of the catalogs
 * ({@code IntervalDefinitionDialog.dateFormat}, {@code MM/dd/yyyy} in English
 * and in Portuguese), with which the legacy Esc puts the text of a date back
 * ({@code IntervalDefinitionDialog.java:164,328}), is not used (DV-144). The
 * open start of "before a date" is an empty text (correction (b), DV-101),
 * with a tip; a date typed in it is read in the same pattern.
 *
 * <p>
 * The intervals edited are read after the dialog closes
 * ({@link #getIntervals()}). UI thread.
 */
public final class IntervalDialog extends Dialog {

    /** The prefix of the SWTBot ids of the fields: {@code <prefix><line>.<field>}. */
    public static final String ID_PREFIX = "iped.rcp.specialized.timeline.interval.";

    /** The SWTBot id of the button that adds an interval. */
    public static final String ADD_ID = ID_PREFIX + "add";

    /** The first year of the native date picker (the {@code DateTime} of SWT). */
    static final int PICKER_FIRST_YEAR = 1752;

    /** The last year of the native date picker. */
    static final int PICKER_LAST_YEAR = 9999;

    private static final int ALERT_MILLIS = 500;

    /** Invalid entries flashed so far (a probe of the SWTBot harness). */
    private static final AtomicInteger ALERTS = new AtomicInteger();

    private final List<Interval> intervals;
    private final ZoneId zone;
    private final PeriodMath math;
    private final String timePattern = Messages.getString("IntervalDefinitionDialog.hourFormat");
    private ScrolledComposite scroller;
    private Composite lines;

    /**
     * @param intervals the intervals of the chart
     * @param zone      the time zone of the chart
     * @param math      the periods of the chart (the interval "Add" makes)
     */
    public IntervalDialog(Shell parent, List<Interval> intervals, ZoneId zone, PeriodMath math) {
        super(parent);
        this.intervals = new ArrayList<>(intervals);
        this.zone = zone;
        this.math = math;
        setShellStyle(getShellStyle() | SWT.RESIZE | SWT.APPLICATION_MODAL);
    }

    /** The intervals as edited. */
    public List<Interval> getIntervals() {
        return List.copyOf(intervals);
    }

    /** Invalid entries flashed so far by any dialog of the process (SWTBot probe). */
    public static int alerts() {
        return ALERTS.get();
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText(Messages.getString("IntervalDefinitionDialog.Title"));
    }

    @Override
    protected Point getInitialSize() {
        Point size = super.getInitialSize();
        // the legacy dialog opens with 500 x 500 and never smaller than 500 x 300
        return new Point(Math.max(500, size.x), Math.max(300, Math.min(500, size.y)));
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        scroller = new ScrolledComposite(area, SWT.V_SCROLL | SWT.H_SCROLL);
        scroller.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        scroller.setExpandHorizontal(true);
        scroller.setExpandVertical(true);
        lines = new Composite(scroller, SWT.NONE);
        lines.setLayout(new GridLayout(6, false));
        scroller.setContent(lines);
        Button add = new Button(area, SWT.PUSH);
        add.setText(Messages.getString("IntervalDefinitionDialog.Add"));
        add.setData(TimelineCanvas.SWTBOT_KEY, ADD_ID);
        add.addListener(SWT.Selection, event -> addInterval());
        noEscapeNorReturn(add);
        buildLines();
        return area;
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent) {
        createButton(parent, IDialogConstants.OK_ID, Messages.getString("IntervalDefinitionDialog.Exit"), true);
    }

    /** "Add" (legacy): an interval of one period of the scale of the chart, the period of now. */
    private void addInterval() {
        long start = math.floor(System.currentTimeMillis());
        intervals.add(Interval.of(start, math.lastMillisecond(start)));
        buildLines();
    }

    private void buildLines() {
        for (Control child : lines.getChildren()) {
            child.dispose();
        }
        for (int line = 0; line < intervals.size(); line++) {
            Label number = new Label(lines, SWT.NONE);
            number.setText(line + ": ");
            dateField(line, true);
            timeField(line, true);
            dateField(line, false);
            timeField(line, false);
            Button delete = new Button(lines, SWT.PUSH);
            delete.setText("x");
            delete.setToolTipText(Messages.getString("IntervalDefinitionDialog.deleteTip"));
            delete.setData(TimelineCanvas.SWTBOT_KEY, ID_PREFIX + line + ".delete");
            int which = line;
            delete.addListener(SWT.Selection, event -> {
                intervals.remove(which);
                getShell().getDisplay().asyncExec(() -> {
                    if (!lines.isDisposed()) {
                        buildLines();
                    }
                });
            });
            noEscapeNorReturn(delete);
        }
        lines.layout(true, true);
        scroller.setMinSize(lines.computeSize(SWT.DEFAULT, SWT.DEFAULT));
    }

    private static String field(boolean start, String what) {
        return (start ? "start" : "end") + what;
    }

    /** The instant of a bound, or {@code null} for an open start. */
    private Long bound(int line, boolean start) {
        Interval interval = intervals.get(line);
        // boxed on both sides: a conditional with a long would unbox the open start
        return start ? interval.start() : Long.valueOf(interval.end());
    }

    private void dateField(int line, boolean start) {
        Long instant = bound(line, start);
        String id = ID_PREFIX + line + "." + field(start, "Date");
        ZonedDateTime at = instant == null ? null : Instant.ofEpochMilli(instant).atZone(zone);
        if (at != null && at.getYear() >= PICKER_FIRST_YEAR && at.getYear() <= PICKER_LAST_YEAR) {
            DateTime picker = new DateTime(lines, SWT.DATE | SWT.DROP_DOWN | SWT.MEDIUM);
            picker.setData(TimelineCanvas.SWTBOT_KEY, id);
            picker.setDate(at.getYear(), at.getMonthValue() - 1, at.getDayOfMonth());
            picker.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
            picker.addListener(SWT.Selection, event -> {
                LocalDate date = LocalDate.of(picker.getYear(), picker.getMonth() + 1, picker.getDay());
                if (!setDate(line, start, date)) {
                    alert(picker);
                    ZonedDateTime kept = Instant.ofEpochMilli(bound(line, start)).atZone(zone);
                    picker.setDate(kept.getYear(), kept.getMonthValue() - 1, kept.getDayOfMonth());
                }
            });
            noEscapeNorReturn(picker);
            return;
        }
        // T269: out of the picker, the date is a text in dd/MM/yyyy in every language (DV-144)
        Text text = new Text(lines, SWT.BORDER);
        text.setData(TimelineCanvas.SWTBOT_KEY, id);
        text.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        if (at == null) {
            String tip = Messages.getString("IntervalDefinitionDialog.openStartTip");
            text.setMessage(tip);
            text.setToolTipText(tip);
        } else {
            text.setText(dateText(instant));
        }
        Runnable restore = () -> text.setText(dateText(bound(line, start)));
        Runnable apply = () -> {
            if (text.getText().equals(dateText(bound(line, start)))) {
                return;
            }
            LocalDate date = TimelineFormats.parseDialogDate(text.getText());
            if (date == null || !setDate(line, start, date)) {
                alert(text);
                text.setFocus();
            } else {
                rebuildLater();
            }
        };
        editable(text, apply, restore);
    }

    private void timeField(int line, boolean start) {
        Long instant = bound(line, start);
        Text text = new Text(lines, SWT.BORDER);
        text.setData(TimelineCanvas.SWTBOT_KEY, ID_PREFIX + line + "." + field(start, "Time"));
        text.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, false, false));
        if (instant == null) {
            // an open start has no time; it gets one with a date
            text.setEditable(false);
            text.setToolTipText(Messages.getString("IntervalDefinitionDialog.openStartTip"));
            return;
        }
        Runnable restore = () -> text.setText(timeOf(bound(line, start)));
        restore.run();
        Runnable apply = () -> {
            if (text.getText().equals(timeOf(bound(line, start)))) {
                return;
            }
            LocalTime time = TimelineFormats.parseTime(text.getText(), timePattern);
            if (time == null || !setTime(line, start, time)) {
                alert(text);
                text.setFocus();
            }
        };
        editable(text, apply, restore);
    }

    private String timeOf(Long instant) {
        return instant == null ? ""
                : TimelineFormats.formatTime(Instant.ofEpochMilli(instant).atZone(zone).toLocalTime(), timePattern);
    }

    /**
     * The text of the date of a bound out of the range of the picker, in the
     * zone of the chart and in {@code dd/MM/yyyy} whatever the language (task
     * T269); empty for an open start.
     */
    private String dateText(Long instant) {
        return instant == null ? ""
                : TimelineFormats.dialogDate(Instant.ofEpochMilli(instant).atZone(zone).toLocalDate());
    }

    /** Enter and the loss of the focus apply the text; Esc puts it back (legacy); neither closes the dialog. */
    private void editable(Text text, Runnable apply, Runnable restore) {
        text.addListener(SWT.Traverse, event -> {
            if (event.detail == SWT.TRAVERSE_ESCAPE) {
                restore.run();
                event.doit = false;
                event.detail = SWT.TRAVERSE_NONE;
            } else if (event.detail == SWT.TRAVERSE_RETURN) {
                apply.run();
                event.doit = false;
                event.detail = SWT.TRAVERSE_NONE;
            }
        });
        text.addListener(SWT.FocusOut, event -> {
            if (!text.isDisposed()) {
                apply.run();
            }
        });
    }

    private static void noEscapeNorReturn(Control control) {
        control.addListener(SWT.Traverse, event -> {
            if (event.detail == SWT.TRAVERSE_ESCAPE || event.detail == SWT.TRAVERSE_RETURN) {
                event.doit = false;
                event.detail = SWT.TRAVERSE_NONE;
            }
        });
    }

    private void rebuildLater() {
        getShell().getDisplay().asyncExec(() -> {
            if (lines != null && !lines.isDisposed()) {
                buildLines();
            }
        });
    }

    /**
     * Sets the date of a bound, keeping its time of day in the zone of the
     * chart (DV-102); an open start takes the start of the day. False when
     * the instant does not exist or the interval would end before it starts.
     */
    private boolean setDate(int line, boolean start, LocalDate date) {
        Long old = bound(line, start);
        LocalTime time = old == null ? LocalTime.MIDNIGHT : Instant.ofEpochMilli(old).atZone(zone).toLocalTime();
        return setBound(line, start, LocalDateTime.of(date, time));
    }

    /** Sets the time of day of a bound, keeping its date in the zone of the chart. */
    private boolean setTime(int line, boolean start, LocalTime time) {
        Long old = bound(line, start);
        if (old == null) {
            return false;
        }
        return setBound(line, start, LocalDateTime.of(Instant.ofEpochMilli(old).atZone(zone).toLocalDate(), time));
    }

    private boolean setBound(int line, boolean start, LocalDateTime local) {
        Interval interval = intervals.get(line);
        try {
            long instant = local.atZone(zone).toInstant().toEpochMilli();
            Interval next = start ? new Interval(instant, interval.end()) : new Interval(interval.start(), instant);
            intervals.set(line, next);
            return true;
        } catch (DateTimeException | ArithmeticException | IllegalArgumentException e) {
            return false;
        }
    }

    /** The legacy alert: the field red for half a second. */
    private void alert(Control control) {
        ALERTS.incrementAndGet();
        Color red = control.getDisplay().getSystemColor(SWT.COLOR_RED);
        control.setBackground(red);
        control.getDisplay().timerExec(ALERT_MILLIS, () -> {
            if (!control.isDisposed()) {
                control.setBackground(null);
            }
        });
    }
}
