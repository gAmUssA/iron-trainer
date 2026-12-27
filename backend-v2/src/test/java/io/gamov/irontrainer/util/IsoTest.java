package io.gamov.irontrainer.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Iso accepts and rejects exactly what two attempts with the JDK formatters do. */
class IsoTest {

    private static final long SEED = 20261226L;
    private static final int CASES = 20_000;
    private static final String[] SHAPES = {
            "2026-06-20T08:09:10Z", "2026-06-20T08:09:10+00:00", "2026-06-20 08:09:10-05:30",
            "2026-06-20T08:09:10", "2026-06-20 08:09", "2026-06-20T08:09:10.123456", "2026-06-20"};
    private static final String ALPHABET = "0123456789-+:.TZtz ";

    @ParameterizedTest
    @CsvSource({
            "2026-06-20T08:09:10Z,             2026-06-20T08:09:10",
            "2026-06-20T08:09:10+00:00,        2026-06-20T08:09:10",
            "2026-06-20T23:30:00-05:00,        2026-06-20T23:30:00",
            "2026-06-20T00:30:00+14:00,        2026-06-20T00:30:00",
            "2026-06-20T08:09:10+18:00,        2026-06-20T08:09:10",
            "2026-06-20T08:09:10+02,           2026-06-20T08:09:10",
            "2026-06-20T08:09:10+02:30:15,     2026-06-20T08:09:10",
            "2026-06-20 08:09:10,              2026-06-20T08:09:10",
            "2026-06-20 08:09:10+00:00,        2026-06-20T08:09:10",
            "2026-06-20T08:09:10,              2026-06-20T08:09:10",
            "2026-06-20T08:09,                 2026-06-20T08:09:00",
            "2026-06-20T08:09Z,                2026-06-20T08:09:00",
            "2026-06-20t08:09:10z,             2026-06-20T08:09:10",
            "2026-06-20T08:09:10.5Z,           2026-06-20T08:09:10.5",
            "2026-06-20T08:09:10.123456789,    2026-06-20T08:09:10.123456789",
            "2024-02-29T08:00:00,              2024-02-29T08:00:00",
            "0001-01-01T00:00:00Z,             0001-01-01T00:00:00",
            "2026-06-20,                       2026-06-20T00:00:00"})
    void accepts(String text, String expected) {
        LocalDateTime want = LocalDateTime.parse(expected);
        assertEquals(want, IsoReference.parseDateTime(text));
        assertEquals(want, Iso.parseDateTime(text));
        assertEquals(want.toLocalDate(), Iso.parseDate(text));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "not a date", "2026", "2026-06", "20260620", "20260620T080910Z",
            "2026-6-20", "2026-06-20T", "2026-06-20Z", "2026-06-20T08", "2026-06-20T8:09:10",
            "2026-13-01T00:00:00Z", "2026-02-29T08:00:00", "2026-02-30", "2026-04-31T08:00:00Z",
            "2026-06-20T24:00:00", "2026-06-20T24:00:00Z", "2026-06-20T25:00:00", "2026-06-20T08:60:00Z",
            "2026-06-20T08:09:60Z", "2026-06-20T08:09:10+18:01", "2026-06-20T08:09:10+19:00",
            "2026-06-20T08:09:10+", "2026-06-20T08:09:10+2", "2026-06-20T08:09:10+0230", "2026-06-20T08:09:10 +02:00",
            "2026-06-20T08:09:10ZZ", "2026-06-20T08:09:10Zjunk", "2026-06-20T08:09:10[UTC]",
            "2026-06-20T08:09:10+02:00[Europe/Paris]", " 2026-06-20T08:09:10Z", "2026-06-20T08:09:10Z ",
            "2026-06-20T08:09:10,5Z", "2026-06-20T08:09:10.1234567890Z"})
    void rejects(String text) {
        assertNull(IsoReference.parseDateTime(text));
        assertNull(Iso.parseDateTime(text));
        assertNull(Iso.parseDate(text));
    }

    @Test
    void agreesWithTheReferenceOnGeneratedText() {
        Random rnd = new Random(SEED);
        int accepted = 0;
        for (int i = 0; i < CASES; i++) {
            StringBuilder text = new StringBuilder(SHAPES[rnd.nextInt(SHAPES.length)]);
            for (int edits = rnd.nextInt(4); edits > 0; edits--) {
                int at = rnd.nextInt(text.length());
                char c = ALPHABET.charAt(rnd.nextInt(ALPHABET.length()));
                switch (rnd.nextInt(3)) {
                    case 0 -> text.setCharAt(at, c);
                    case 1 -> text.insert(at, c);
                    default -> text.deleteCharAt(at);
                }
            }
            String value = text.toString();
            LocalDateTime expected = IsoReference.parseDateTime(value);
            assertEquals(expected, Iso.parseDateTime(value), value);
            LocalDate day = expected == null ? null : expected.toLocalDate();
            assertEquals(day, Iso.parseDate(value), value);
            if (expected != null) accepted++;
        }
        assertTrue(accepted > CASES / 4 && accepted < CASES * 3 / 4, "both outcomes occur: " + accepted);
    }
}
