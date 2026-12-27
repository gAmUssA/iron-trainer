package io.gamov.irontrainer.strava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.athlete.Athlete;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Which activities an archive import stores and counts around the history cutoff.
 * Every archive row points at a file with a steady 200 W; the CSV itself says 111 W,
 * so a stored power of 200 means the file was read. */
@QuarkusTest
class StravaImportCutoffTest {

    private static final LocalDate CUTOFF = LocalDate.of(2021, 6, 15);
    private static final String BEFORE = "Jun 14, 2021, 11:59:59 PM";
    private static final String FIRST_KEPT = "Jun 15, 2021, 12:00:00 AM";
    private static final long ID = 920_000_000L;

    @Inject
    StravaSync sync;

    @TempDir
    Path tmp;

    private int aid;

    @BeforeEach
    void createAthlete() {
        aid = QuarkusTransaction.requiringNew().call(() -> {
            Athlete a = new Athlete();
            a.persist();
            return a.id;
        });
    }

    @AfterEach
    void removeRows() {
        QuarkusTransaction.requiringNew().run(() -> Athlete.deleteById(aid));   // cascades
    }

    @Test
    void theDayBeforeTheCutoffIsPrunedUnreadAndTheCutoffDayIsKept() throws Exception {
        Map<String, Object> r = sync.importArchive(aid, zip(row(1, BEFORE), row(2, FIRST_KEPT)), CUTOFF);

        assertCounts(r, 2, 2, 1, 1, 1);
        assertEquals(Map.of(ID + 2, 200.0), storedPower());
    }

    @Test
    void datesThatDoNotParseAreReadAndLeftToTheDatabaseComparison() throws Exception {
        Map<String, Object> r = sync.importArchive(aid, zip(
                row(1, "2019-05-01T07:00:00Z"),
                row(2, "1 mai 2019 07:00:00"),
                row(3, "2021-07-01T07:00:00Z"),
                row(4, "not a date")), CUTOFF);

        assertCounts(r, 4, 4, 4, 2, 2);
        assertEquals(Map.of(ID + 3, 200.0, ID + 4, 200.0), storedPower());
    }

    @Test
    void theLastRowOfARepeatedIdDecidesWhetherItIsKept() throws Exception {
        Map<String, Object> r = sync.importArchive(aid, zip(
                row(1, BEFORE), row(1, FIRST_KEPT),
                row(2, FIRST_KEPT), row(2, BEFORE)), CUTOFF);

        assertCounts(r, 4, 2, 2, 1, 1);
        assertEquals(Map.of(ID + 1, 200.0), storedPower());
    }

    @Test
    void aStoredActivityThatTheArchiveDatesBeforeTheCutoffIsStillPruned() throws Exception {
        sync.importArchive(aid, zip(row(1, FIRST_KEPT), row(2, FIRST_KEPT)), CUTOFF);

        Map<String, Object> r = sync.importArchive(aid, zip(row(1, BEFORE)), CUTOFF);

        assertCounts(r, 1, 1, 0, 1, 1);
        assertEquals(Map.of(ID + 2, 200.0), storedPower());
    }

    @Test
    void withoutACutoffEveryFileIsReadAndNothingIsPruned() throws Exception {
        Map<String, Object> r = sync.importArchive(aid,
                zip(row(1, "Jan 1, 2001, 7:00:00 AM"), row(2, FIRST_KEPT)), null);

        assertCounts(r, 2, 2, 2, 0, 2);
        assertEquals(Map.of(ID + 1, 200.0, ID + 2, 200.0), storedPower());
    }

    @Test
    void theCutoffIsHistoryYearsBackFromTodayAndAbsentWhenZero() {
        StravaSync s = new StravaSync();
        s.historyYears = 5;
        assertEquals(LocalDate.of(2021, 6, 15), s.historyCutoffDate(LocalDate.of(2026, 6, 15)));
        s.historyYears = 0;
        assertNull(s.historyCutoffDate(LocalDate.of(2026, 6, 15)));
    }

    private static void assertCounts(Map<String, Object> r, int parsed, int upserted, int withStreams,
            int pruned, int total) {
        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("parsed", parsed);
        expected.put("upserted", upserted);
        expected.put("with_streams", withStreams);
        expected.put("pruned_old", pruned);
        expected.put("total_activities", total);
        Map<String, Object> actual = new LinkedHashMap<>(r);
        actual.keySet().retainAll(expected.keySet());
        assertEquals(expected, actual);
    }

    private Map<Long, Double> storedPower() {
        return QuarkusTransaction.requiringNew().call(() -> {
            Map<Long, Double> out = new TreeMap<>();
            for (Activity a : Activity.<Activity>list("athleteId", aid)) {
                out.put(a.id, a.weightedPower);
            }
            return out;
        });
    }

    private static String row(int n, String date) {
        return (ID + n) + ",\"" + date + "\",Ride " + n + ",Ride,3600,3600,30000,111,activities/ride.gpx";
    }

    private Path zip(String... rows) throws Exception {
        String csv = "Activity ID,Activity Date,Activity Name,Activity Type,Elapsed Time,Moving Time,"
                + "Distance,Average Watts,Filename\n" + String.join("\n", rows) + "\n";
        String gpx = "<gpx>" + "<trkpt><power>200</power><hr>150</hr></trkpt>".repeat(60) + "</gpx>";
        Path zip = Files.createTempFile(tmp, "export", ".zip");
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(zip))) {
            put(z, "activities.csv", csv);
            put(z, "activities/ride.gpx", gpx);
        }
        return zip;
    }

    private static void put(ZipOutputStream z, String name, String text) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        z.write(text.getBytes(StandardCharsets.UTF_8));
        z.closeEntry();
    }
}
