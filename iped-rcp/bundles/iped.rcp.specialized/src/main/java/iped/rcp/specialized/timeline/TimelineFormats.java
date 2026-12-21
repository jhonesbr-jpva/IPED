package iped.rcp.specialized.timeline;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.SignStyle;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The texts of dates of the time chart (task T141), in the time zone of the
 * chart (correction (a) of the user decision DS-07, DV-100): the date of the
 * items of the plot menu, the ISO texts of the rotated labels, the offset and
 * the name of a zone, and the date and time fields of the dialog of the
 * intervals (a date out of the range of the native picker in
 * {@link #DIALOG_DATE_PATTERN} in every language, task T269). A year is
 * written without the {@code +} a
 * {@code DateTimeFormatter} puts on a year of more than four digits, so the
 * end of "after a date" ({@code Long.MAX_VALUE}, the year 292278994) reads as
 * the legacy wrote it.
 *
 * <p>
 * No toolkit; immutable formatters, thread-safe.
 */
public final class TimelineFormats {

    /**
     * {@code dd/MM/yyyy} with the calendar year (correction (b) of DS-07,
     * DV-101; the legacy {@code dd/MM/YYYY} writes the week year,
     * {@code PlotPopupMenu.java:22}).
     */
    private static final DateTimeFormatter MENU_DATE = new DateTimeFormatterBuilder()
            .appendValue(ChronoField.DAY_OF_MONTH, 2).appendLiteral('/').appendValue(ChronoField.MONTH_OF_YEAR, 2)
            .appendLiteral('/').appendValue(ChronoField.YEAR, 4, 10, SignStyle.NORMAL).toFormatter(Locale.ROOT);

    /**
     * {@code yyyy-MM-dd'T'HH:mm:ssX} of the legacy rotated labels
     * ({@code IpedDateAxis.ISO8601DATEFORMAT}), the offset {@code Z} at UTC,
     * else the hours and the minutes that are not zero.
     */
    private static final DateTimeFormatter ISO = new DateTimeFormatterBuilder()
            .appendValue(ChronoField.YEAR, 4, 10, SignStyle.NORMAL).appendLiteral('-')
            .appendValue(ChronoField.MONTH_OF_YEAR, 2).appendLiteral('-').appendValue(ChronoField.DAY_OF_MONTH, 2)
            .appendLiteral('T').appendValue(ChronoField.HOUR_OF_DAY, 2).appendLiteral(':')
            .appendValue(ChronoField.MINUTE_OF_HOUR, 2).appendLiteral(':').appendValue(ChronoField.SECOND_OF_MINUTE, 2)
            .appendOffset("+HHmm", "Z").toFormatter(Locale.ROOT);

    private static final DateTimeFormatter OFFSET = new DateTimeFormatterBuilder().appendOffset("+HH:MM", "+00:00")
            .toFormatter(Locale.ROOT);

    private TimelineFormats() {
    }

    /** The date of the items "before/after a date" of the plot menu ({@code dd/MM/yyyy} in {@code zone}). */
    public static String menuDate(long epochMillis, ZoneId zone) {
        return MENU_DATE.format(Instant.ofEpochMilli(epochMillis).atZone(zone));
    }

    /** The ISO text of an instant in {@code zone}, as the rotated labels of the chart show it. */
    public static String iso(long epochMillis, ZoneId zone) {
        return ISO.format(Instant.ofEpochMilli(epochMillis).atZone(zone));
    }

    /**
     * The standard offset of {@code zone} at {@code at}, {@code ±HH:MM}, as
     * the legacy axis and zone menu show the raw offset of a zone
     * ({@code DateUtil.getTimezoneOffsetInformation}), with the sign and the
     * two digits of each field (the legacy writes {@code -3:00}).
     */
    public static String offset(ZoneId zone, Instant at) {
        ZoneOffset standard = zone.getRules().getStandardOffset(at);
        return OFFSET.format(standard);
    }

    /** The long display name of {@code zone} in {@code locale} (legacy {@code TimeZone.getDisplayName()}). */
    public static String zoneName(ZoneId zone, Locale locale) {
        return TimeZone.getTimeZone(zone).getDisplayName(false, TimeZone.LONG, locale);
    }

    /** The item of a zone in the zone menu: {@code <zone id>(±HH:MM)} (legacy {@code TimePeriodSelectionPopupMenu}). */
    public static String zoneItem(ZoneId zone, Instant at) {
        return zone.getId() + "(" + offset(zone, at) + ")";
    }

    // ------------------------------------------------------------------
    // the fields of the dialog of the intervals

    /**
     * The pattern of a date of the dialog of the intervals out of the range of
     * the native picker (task T269; inventory TL-11): {@code dd/MM/yyyy} in
     * every language, the pattern in which the legacy {@code JDateChooser}
     * shows and reads every date of the dialog
     * ({@code IntervalDefinitionDialog.java:245,254}). The pattern of the
     * catalogs ({@code IntervalDefinitionDialog.dateFormat}: {@code MM/dd/yyyy}
     * in the root and in the pt-BR catalogs, {@code dd/MM/yyyy} in the other
     * four) is not used: the legacy uses it only to put the text of a date back
     * on Esc ({@code IntervalDefinitionDialog.java:164,328}), which then mixes
     * the two patterns in the same field (divergence DV-144).
     */
    public static final String DIALOG_DATE_PATTERN = "dd/MM/yyyy";

    /** A field of a date or time pattern of the catalogs. */
    private record Token(char letter, int count, String literal) {
    }

    /**
     * The text of a date of the dialog of the intervals out of the range of
     * the native picker, in {@link #DIALOG_DATE_PATTERN} whatever the language
     * (task T269); the year with at least four digits and no sign.
     */
    public static String dialogDate(LocalDate date) {
        return formatDate(date, DIALOG_DATE_PATTERN);
    }

    /**
     * The date {@code text} writes in {@link #DIALOG_DATE_PATTERN}, strictly,
     * or {@code null} (task T269): a text in another pattern, such as the
     * {@code MM/dd/yyyy} of the root catalog, is refused when it is not a date
     * in this one.
     */
    public static LocalDate parseDialogDate(String text) {
        return parseDate(text, DIALOG_DATE_PATTERN);
    }

    /**
     * The tokens of a pattern of the catalogs ({@code IntervalDefinitionDialog.dateFormat},
     * {@code .hourFormat}): the letters {@code d}, {@code M}, {@code y},
     * {@code H}, {@code m} and {@code s}; any other character is literal.
     */
    private static List<Token> tokens(String pattern) {
        List<Token> tokens = new ArrayList<>();
        int i = 0;
        while (i < pattern.length()) {
            char c = pattern.charAt(i);
            int j = i;
            while (j < pattern.length() && pattern.charAt(j) == c) {
                j++;
            }
            if ("dMyHms".indexOf(c) >= 0) {
                tokens.add(new Token(c, j - i, null));
            } else {
                tokens.add(new Token('\0', 0, pattern.substring(i, j)));
            }
            i = j;
        }
        return tokens;
    }

    /** {@code date} in {@code pattern}; the year with at least four digits and no sign. */
    public static String formatDate(LocalDate date, String pattern) {
        StringBuilder text = new StringBuilder();
        for (Token token : tokens(pattern)) {
            switch (token.letter()) {
                case 'd' -> pad(text, date.getDayOfMonth(), token.count());
                case 'M' -> pad(text, date.getMonthValue(), token.count());
                case 'y' -> pad(text, date.getYear(), Math.max(4, token.count()));
                case '\0' -> text.append(token.literal());
                default -> {
                    // a time letter in a date pattern writes nothing
                }
            }
        }
        return text.toString();
    }

    /** {@code time} in {@code pattern} ({@code HH:mm:ss}). */
    public static String formatTime(LocalTime time, String pattern) {
        StringBuilder text = new StringBuilder();
        for (Token token : tokens(pattern)) {
            switch (token.letter()) {
                case 'H' -> pad(text, time.getHour(), token.count());
                case 'm' -> pad(text, time.getMinute(), token.count());
                case 's' -> pad(text, time.getSecond(), token.count());
                case '\0' -> text.append(token.literal());
                default -> {
                    // a date letter in a time pattern writes nothing
                }
            }
        }
        return text.toString();
    }

    private static void pad(StringBuilder text, int value, int width) {
        String digits = Integer.toString(Math.abs(value));
        if (value < 0) {
            text.append('-');
        }
        for (int i = digits.length(); i < width; i++) {
            text.append('0');
        }
        text.append(digits);
    }

    /**
     * The date {@code text} writes in {@code pattern}, strictly (no rolling
     * of an invalid day), or {@code null}; the year of one to nine digits.
     */
    public static LocalDate parseDate(String text, String pattern) {
        int[] fields = parse(text, pattern, "dMy");
        if (fields == null) {
            return null;
        }
        try {
            return LocalDate.of(fields[2], fields[1], fields[0]);
        } catch (DateTimeException e) {
            return null;
        }
    }

    /** The time {@code text} writes in {@code pattern}, strictly, or {@code null}. */
    public static LocalTime parseTime(String text, String pattern) {
        int[] fields = parse(text, pattern, "Hms");
        if (fields == null) {
            return null;
        }
        try {
            return LocalTime.of(fields[0], fields[1], fields[2]);
        } catch (DateTimeException e) {
            return null;
        }
    }

    /** The values of the {@code letters} of {@code pattern} in {@code text}, in the order of the letters, or {@code null}. */
    private static int[] parse(String text, String pattern, String letters) {
        if (text == null) {
            return null;
        }
        StringBuilder regex = new StringBuilder();
        List<Character> order = new ArrayList<>();
        for (Token token : tokens(pattern)) {
            if (token.letter() == '\0') {
                regex.append(Pattern.quote(token.literal()));
            } else if (letters.indexOf(token.letter()) >= 0) {
                regex.append(token.letter() == 'y' ? "(\\d{1,9})" : "(\\d{1,2})");
                order.add(token.letter());
            } else {
                return null;
            }
        }
        Matcher matcher = Pattern.compile(regex.toString()).matcher(text.trim());
        if (!matcher.matches() || order.size() != letters.length()) {
            return null;
        }
        int[] values = new int[letters.length()];
        for (int i = 0; i < order.size(); i++) {
            values[letters.indexOf(order.get(i))] = Integer.parseInt(matcher.group(i + 1));
        }
        return values;
    }
}
