package io.gamov.irontrainer.coverage;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** Says for each day what one source has, and when it has nothing, whether anyone asked (ADR 0088). */
public final class SourceCoverage {

    public static final String RECORDED = "recorded";
    public static final String PARTIAL = "partial";
    /** Nothing stored, although the source was read for this day. The cause is unknown. */
    public static final String NONE = "none";
    /** Nothing stored, and no successful sync is known to have covered this day. */
    public static final String UNCHECKED = "unchecked";
    public static final String BEFORE_START = "before_start";
    public static final String TODAY = "today";

    private SourceCoverage() {}

    /** Consecutive days with the same state and the same missing parts. */
    public record Run(LocalDate from, LocalDate to, String state, List<String> missing) {
        public int days() {
            return (int) (to.toEpochDay() - from.toEpochDay()) + 1;
        }
    }

    /** A sync that read every day from {@code from} up to, not including, {@code until}. */
    public record Window(LocalDate from, LocalDate until) {
        public boolean covers(LocalDate day) {
            return !day.isBefore(from) && day.isBefore(until);
        }
    }

    /** @param firstDay the source's first stored day ever, null when it has none
     * @param missingByDay the parts each stored day lacks, empty for a complete day
     * @param checked whether a successful sync is known to have read a day */
    public static List<Run> runs(LocalDate from, LocalDate today, LocalDate firstDay,
            Map<LocalDate, List<String>> missingByDay, Predicate<LocalDate> checked) {
        List<Run> out = new ArrayList<>();
        for (LocalDate day = from; !day.isAfter(today); day = day.plusDays(1)) {
            List<String> missing = missingByDay.get(day);
            String state;
            if (day.equals(today)) {
                state = TODAY;
            } else if (firstDay == null || day.isBefore(firstDay)) {
                state = BEFORE_START;
            } else if (missing != null) {
                state = missing.isEmpty() ? RECORDED : PARTIAL;
            } else {
                state = checked.test(day) ? NONE : UNCHECKED;
            }
            List<String> parts = PARTIAL.equals(state) ? missing : List.of();
            Run last = out.isEmpty() ? null : out.getLast();
            if (last != null && last.state().equals(state) && last.missing().equals(parts)) {
                out.set(out.size() - 1, new Run(last.from(), day, state, parts));
            } else {
                out.add(new Run(day, day, state, parts));
            }
        }
        return out;
    }

    /** Days per state. Today and the days before the source started are not judged. */
    public static Map<String, Integer> counts(List<Run> runs) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String state : List.of(RECORDED, PARTIAL, NONE, UNCHECKED)) {
            out.put(state, 0);
        }
        for (Run r : runs) {
            out.computeIfPresent(r.state(), (state, n) -> n + r.days());
        }
        return out;
    }

    /** Stored timestamps are ISO text. Rows from before the offset was written are UTC. */
    static Instant instant(String iso) {
        if (iso == null) {
            return null;
        }
        String text = iso.strip().replace(' ', 'T');
        try {
            return OffsetDateTime.parse(text).toInstant();
        } catch (DateTimeParseException noOffset) {
            try {
                return LocalDateTime.parse(text).toInstant(ZoneOffset.UTC);
            } catch (DateTimeParseException unreadable) {
                return null;
            }
        }
    }

    static LocalDate day(Instant at, ZoneId zone) {
        return at == null ? null : at.atZone(zone).toLocalDate();
    }

    static Instant latest(Instant... candidates) {
        Instant best = null;
        for (Instant c : candidates) {
            if (c != null && (best == null || c.isAfter(best))) {
                best = c;
            }
        }
        return best;
    }
}
