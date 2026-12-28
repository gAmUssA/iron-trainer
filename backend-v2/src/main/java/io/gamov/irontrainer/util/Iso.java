package io.gamov.irontrainer.util;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.chrono.IsoChronology;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;

/** Parse a stored start_date the way Python's
 * datetime.fromisoformat(s.replace("Z","+00:00")) does — accepting a date-only
 * value, a 'T' OR space separator, and an optional offset — then take the naive
 * wall-clock (offset stripped) or the calendar date. Shared by dedup (event
 * timestamps) and the metrics rebuild (day bucketing) so they parse identically. */
public final class Iso {

    // ISO_OFFSET_DATE_TIME with the offset optional: a value without one parses
    // at the first attempt instead of through a thrown and caught exception.
    private static final DateTimeFormatter WALL_CLOCK = new DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .append(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
            .optionalStart().parseLenient().appendOffsetId().parseStrict().optionalEnd()
            .toFormatter()
            .withResolverStyle(ResolverStyle.STRICT)
            .withChronology(IsoChronology.INSTANCE);

    private Iso() {}

    /** Naive wall-clock LocalDateTime, or null if unparseable (Python skips). */
    public static LocalDateTime parseDateTime(String s) {
        if (s == null) return null;
        String v = s.replace("Z", "+00:00").replace(' ', 'T');
        try {
            if (v.length() == 10) return LocalDate.parse(v).atStartOfDay();
            return LocalDateTime.parse(v, WALL_CLOCK);  // strip offset, keep wall-clock
        } catch (Exception e) {
            return null;
        }
    }

    /** The calendar date (Python .date()), or null. */
    public static LocalDate parseDate(String s) {
        LocalDateTime dt = parseDateTime(s);
        return dt == null ? null : dt.toLocalDate();
    }
}
