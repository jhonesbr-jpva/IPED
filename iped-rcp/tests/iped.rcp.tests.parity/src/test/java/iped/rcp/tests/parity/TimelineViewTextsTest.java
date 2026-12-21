package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Paint;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

import org.jfree.chart.ChartColor;
import org.junit.jupiter.api.Test;

import iped.rcp.core.i18n.Messages;
import iped.rcp.specialized.timeline.SeriesPalette;
import iped.rcp.specialized.timeline.TimeAxisTicks;
import iped.rcp.specialized.timeline.TimeAxisTicks.Field;
import iped.rcp.specialized.timeline.TimeAxisTicks.Tick;
import iped.rcp.specialized.timeline.TimeAxisTicks.Unit;
import iped.rcp.specialized.timeline.TimelineFormats;

/**
 * The texts, colors and ticks of the SWT time chart of task T141, without a
 * display (inventories TL-05, TL-06, TL-07 and TL-11; user decision DS-07): the
 * palette of the series is the default sequence of JFreeChart, which the
 * legacy legend cycles; the date of the plot menu is the calendar year in the
 * zone of the chart (DV-101: the legacy week year shows 31/12/2024 as
 * 31/12/2025); the texts of the dialog of the intervals read and write the
 * year 292278994 of the end of "after a date" without a sign and refuse what
 * does not exist, a date out of the native picker in {@code dd/MM/yyyy} in
 * every language (task T269); the ticks of the date axis have the labels in two
 * levels of the legacy axis.
 */
class TimelineViewTextsTest {

    private static final ZoneId UTC = ZoneId.of("UTC");
    private static final ZoneId SAO_PAULO = ZoneId.of("America/Sao_Paulo");

    private static long at(String offsetDateTime) {
        return OffsetDateTime.parse(offsetDateTime).toInstant().toEpochMilli();
    }

    /** The colors of the series are the default paint sequence of JFreeChart, in its order and cycling. */
    @Test
    void theSeriesTakeTheDefaultColorsOfJFreeChart() {
        Paint[] legacy = ChartColor.createDefaultPaintArray();
        assertEquals(legacy.length, SeriesPalette.size());
        for (int i = 0; i < legacy.length; i++) {
            assertEquals(((Color) legacy[i]).getRGB() & 0xFFFFFF, SeriesPalette.rgb(i), "color " + i);
        }
        assertEquals(SeriesPalette.rgb(0), SeriesPalette.rgb(legacy.length), "the sequence starts again");
    }

    /**
     * DV-101: the date of "filter/highlight before/after" is the calendar
     * year in the zone of the chart; the legacy {@code dd/MM/YYYY} writes the
     * week year of the zone of the JVM.
     */
    @Test
    void theDateOfThePlotMenuIsTheCalendarYearInTheZoneOfTheChart() {
        long lastDayOf2024 = at("2024-12-31T12:00:00Z");
        assertEquals("31/12/2024", TimelineFormats.menuDate(lastDayOf2024, UTC));
        SimpleDateFormat legacy = new SimpleDateFormat("dd/MM/YYYY", Locale.forLanguageTag("pt-BR"));
        legacy.setTimeZone(TimeZone.getTimeZone("UTC"));
        assertEquals("31/12/2025", legacy.format(new Date(lastDayOf2024)), "the legacy week year");
        // 01:00 UTC of the first of January is still the 31st of December in Sao Paulo
        assertEquals("31/12/2024", TimelineFormats.menuDate(at("2025-01-01T01:00:00Z"), SAO_PAULO));
        assertEquals("01/01/2025", TimelineFormats.menuDate(at("2025-01-01T01:00:00Z"), UTC));
    }

    /** The rotated labels: the legacy ISO layout in the zone of the chart, the end of "after" without a sign. */
    @Test
    void theIsoLabelsAreInTheZoneOfTheChart() {
        assertEquals("2021-03-28T03:30:00+02", TimelineFormats.iso(at("2021-03-28T01:30:00Z"), ZoneId.of("Europe/Berlin")));
        assertEquals("2021-03-28T01:30:00Z", TimelineFormats.iso(at("2021-03-28T01:30:00Z"), UTC));
        assertEquals("292278994-08-17T07:12:55Z", TimelineFormats.iso(Long.MAX_VALUE, UTC));
        assertEquals("2021-03-28T07:00:00+0530", TimelineFormats.iso(at("2021-03-28T01:30:00Z"), ZoneId.of("Asia/Kolkata")));
        assertEquals("-03:00", TimelineFormats.offset(SAO_PAULO, java.time.Instant.ofEpochMilli(at("2021-03-28T01:30:00Z"))));
        assertEquals("+05:30", TimelineFormats.offset(ZoneId.of("Asia/Kolkata"), java.time.Instant.EPOCH));
    }

    /**
     * Task T269 (inventory TL-11; DV-144): the date of the dialog of the
     * intervals out of the range of the native picker — the end of "after a
     * date", the year 292278994, or a date before 1752 — is written, read and
     * put back in {@code dd/MM/yyyy} in each of the six languages of the UI,
     * the pattern of the legacy {@code JDateChooser}
     * ({@code IntervalDefinitionDialog.java:245,254}), whatever the pattern of
     * the catalog of the language ({@code IntervalDefinitionDialog.dateFormat}):
     * in English and in Portuguese the catalog says {@code MM/dd/yyyy}, which
     * the dialog wrote before ({@code 08/17/292278994}); in the other four it
     * says {@code dd/MM/yyyy}, and the text is the one of before. A text in the
     * pattern of the root catalog is refused when it is not a date in
     * {@code dd/MM/yyyy}.
     */
    @Test
    void theDateOutOfTheNativePickerIsDayMonthYearInEveryLanguage() throws Throwable {
        LocalDate far = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(Long.MAX_VALUE), UTC).toLocalDate();
        // the legacy JDateChooser of the dialog shows and reads every date in dd/MM/yyyy
        SimpleDateFormat chooser = new SimpleDateFormat("dd/MM/yyyy", Locale.ROOT);
        chooser.setTimeZone(TimeZone.getTimeZone("UTC"));
        assertEquals("17/08/292278994", chooser.format(new Date(Long.MAX_VALUE)), "the legacy date chooser");
        assertEquals("dd/MM/yyyy", TimelineFormats.DIALOG_DATE_PATTERN);
        for (String tag : List.of("en", "pt-BR", "de-DE", "es-AR", "fr-FR", "it-IT")) {
            Locale locale = Locale.forLanguageTag(tag);
            UiLocale.run(locale, () -> {
                String catalog = Messages.getString("IntervalDefinitionDialog.dateFormat");
                assertEquals("17/08/292278994", TimelineFormats.dialogDate(far), tag + ": the end of 'after a date'");
                assertEquals(far, TimelineFormats.parseDialogDate("17/08/292278994"), tag + ": read back");
                assertNull(TimelineFormats.parseDialogDate("08/17/292278994"),
                        tag + ": the pattern of the root catalog is refused (the 17th month)");
                assertEquals("05/03/1500", TimelineFormats.dialogDate(LocalDate.of(1500, 3, 5)),
                        tag + ": any date out of the picker");
                assertEquals(LocalDate.of(1500, 3, 5), TimelineFormats.parseDialogDate("05/03/1500"), tag);
                if (locale.getLanguage().equals("en") || locale.getLanguage().equals("pt")) {
                    assertEquals("MM/dd/yyyy", catalog, tag + ": the pattern of the catalog");
                    assertEquals("08/17/292278994", TimelineFormats.formatDate(far, catalog),
                            tag + ": the text before T269");
                } else {
                    assertEquals("dd/MM/yyyy", catalog, tag + ": the pattern of the catalog");
                    assertEquals(TimelineFormats.formatDate(far, catalog), TimelineFormats.dialogDate(far),
                            tag + ": the text of before");
                }
            });
        }
    }

    /**
     * The fields of the dialog of the intervals: the patterns of the date and
     * of the time, the year of more than four digits written and read without
     * a sign, and nothing that does not exist.
     */
    @Test
    void theFieldsOfTheDialogReadWhatTheyWriteAndRefuseTheRest() {
        LocalDate far = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(Long.MAX_VALUE), UTC).toLocalDate();
        assertEquals("17/08/292278994", TimelineFormats.formatDate(far, "dd/MM/yyyy"));
        assertEquals(far, TimelineFormats.parseDate("17/08/292278994", "dd/MM/yyyy"));
        assertEquals("08/17/292278994", TimelineFormats.formatDate(far, "MM/dd/yyyy"));
        assertEquals(far, TimelineFormats.parseDate("08/17/292278994", "MM/dd/yyyy"));
        assertEquals("05/03/0099", TimelineFormats.formatDate(LocalDate.of(99, 3, 5), "dd/MM/yyyy"));
        assertNull(TimelineFormats.parseDate("31/02/2024", "dd/MM/yyyy"), "the 31st of February does not exist");
        assertNull(TimelineFormats.parseDate("2024-02-01", "dd/MM/yyyy"));
        assertNull(TimelineFormats.parseDate("", "dd/MM/yyyy"));
        assertEquals(LocalDate.of(2024, 2, 29), TimelineFormats.parseDate(" 29/2/2024 ", "dd/MM/yyyy"));

        assertEquals("15:30:00", TimelineFormats.formatTime(LocalTime.of(15, 30), "HH:mm:ss"));
        assertEquals(LocalTime.of(15, 30), TimelineFormats.parseTime("15:30:00", "HH:mm:ss"));
        assertNull(TimelineFormats.parseTime("25:00:00", "HH:mm:ss"));
        assertNull(TimelineFormats.parseTime("12:60:00", "HH:mm:ss"));
        assertNull(TimelineFormats.parseTime("12:00", "HH:mm:ss"));
    }

    /**
     * The labels in two levels of the legacy date axis: the long one when the
     * upper field changes (the month for the days, the day for the hours),
     * else the short one; the ticks aligned in the zone of the chart.
     */
    @Test
    void theTicksOfTheDateAxisHaveTheLabelsOfTheLegacyAxis() {
        Unit day = TimeAxisTicks.UNITS.stream().filter(u -> u.field() == Field.DAY && u.count() == 1).findFirst()
                .orElseThrow();
        List<Tick> days = TimeAxisTicks.ticks(day, at("2024-01-30T00:00:00Z"), at("2024-02-02T00:00:00Z"), UTC,
                Locale.ENGLISH);
        assertEquals(List.of("30-Jan\n2024", "31-Jan", "1-Feb\n2024", "2-Feb"),
                days.stream().map(Tick::label).toList());
        assertEquals(at("2024-01-30T00:00:00Z"), days.get(0).epochMillis());

        Unit sixHours = TimeAxisTicks.UNITS.stream().filter(u -> u.field() == Field.HOUR && u.count() == 6)
                .findFirst().orElseThrow();
        List<Tick> hours = TimeAxisTicks.ticks(sixHours, at("2024-01-30T20:00:00-03:00"),
                at("2024-01-31T07:00:00-03:00"), SAO_PAULO, Locale.ENGLISH);
        assertEquals(List.of("00:00\n31-Jan-2024", "06:00"), hours.stream().map(Tick::label).toList(),
                "aligned on the hours of Sao Paulo");

        // a wider range takes a larger unit, and the labels of the chosen unit fit
        Unit narrow = TimeAxisTicks.choose(at("2024-01-01T00:00:00Z"), at("2024-01-08T00:00:00Z"), 1000,
                line -> line.length() * 7, UTC, Locale.ENGLISH);
        Unit wide = TimeAxisTicks.choose(at("1990-01-01T00:00:00Z"), at("2024-01-08T00:00:00Z"), 1000,
                line -> line.length() * 7, UTC, Locale.ENGLISH);
        assertTrue(narrow.nominalMillis() < wide.nominalMillis(), narrow + " " + wide);
        assertEquals(Field.YEAR, wide.field());
        assertFalse(TimeAxisTicks.ticks(wide, at("1990-01-01T00:00:00Z"), at("2024-01-08T00:00:00Z"), UTC,
                Locale.ENGLISH).isEmpty());
    }
}
