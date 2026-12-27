package io.gamov.irontrainer.util;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;

/** Two attempts with the JDK's own formatters, with an offset and then without:
 * defines what {@link Iso} accepts and returns. Test oracle. */
public final class IsoReference {

    private IsoReference() {}

    public static LocalDateTime parseDateTime(String s) {
        if (s == null) return null;
        String v = s.replace("Z", "+00:00").replace(' ', 'T');
        try {
            if (v.length() == 10) return LocalDate.parse(v).atStartOfDay();
            try {
                return OffsetDateTime.parse(v).toLocalDateTime();
            } catch (DateTimeParseException e) {
                return LocalDateTime.parse(v);
            }
        } catch (Exception e) {
            return null;
        }
    }

    public static LocalDate parseDate(String s) {
        LocalDateTime dt = parseDateTime(s);
        return dt == null ? null : dt.toLocalDate();
    }
}
