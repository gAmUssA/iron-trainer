package io.gamov.irontrainer.strava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.garmin.fit.BufferEncoder;
import com.garmin.fit.DateTime;
import com.garmin.fit.FileIdMesg;
import com.garmin.fit.Fit;
import com.garmin.fit.Manufacturer;
import com.garmin.fit.RecordMesg;
import io.gamov.irontrainer.activity.Activity;
import io.gamov.irontrainer.activity.ActivityHrDrift;
import io.gamov.irontrainer.activity.SessionHalves;
import io.gamov.irontrainer.athlete.Athlete;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.function.IntUnaryOperator;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What an archive import measures and stores for heart-rate drift, from real file formats.
 * The recordings last 95 minutes, or 125 for a ride, with a reading every 5 seconds. */
@QuarkusTest
class StravaImportDriftTest {

    private static final long ID = 930_000_000L;
    private static final Instant START = Instant.parse("2024-05-01T07:00:00Z");
    private static final int RUN_S = 95 * 60;
    private static final int RIDE_S = 125 * 60;
    private static final double MPS = 3;

    @Inject
    StravaSync sync;

    @TempDir
    Path tmp;

    private int aid;
    private int other;

    @BeforeEach
    void createAthletes() {
        aid = athlete();
        other = athlete();
    }

    @AfterEach
    void removeRows() {
        QuarkusTransaction.requiringNew().run(() -> Athlete.delete("id in ?1", List.of(aid, other)));
        assertEquals(0L, QuarkusTransaction.requiringNew().call(
                () -> ActivityHrDrift.count("athleteId in ?1", List.of(aid, other))));
    }

    @Test
    void gpxTcxAndFitGiveTheSameMeasurement() throws Exception {
        IntUnaryOperator hr = drifting(RUN_S, 140, 147);
        importInto(aid, row(1, "Run", RUN_S, "a.gpx") + row(2, "Run", RUN_S, "a.tcx") + row(3, "Run", RUN_S, "a.fit"),
                Map.of("a.gpx", gpx(RUN_S, hr), "a.tcx", tcx(RUN_S, hr), "a.fit", fit(RUN_S, hr, null, true)));

        Map<Long, SessionHalves> halves = halves(aid);
        assertEquals(3, halves.size());
        halves.forEach((id, h) -> {
            assertNull(h.reason(), id + " " + h);
            assertEquals(RUN_S, h.movingS());
            assertEquals(140, h.hrFirst(), 0.1);
            assertEquals(147, h.hrSecond(), 0.1);
            assertEquals(MPS, h.outputFirst(), 0.02);
            assertEquals(MPS, h.outputSecond(), 0.02);
        });
    }

    @Test
    void aRideIsMeasuredByPower() throws Exception {
        importInto(aid, row(1, "Ride", RIDE_S, "ride.fit"),
                Map.of("ride.fit", fit(RIDE_S, drifting(RIDE_S, 130, 140), 180, true)));
        SessionHalves h = halves(aid).get(ID + 1);
        assertNull(h.reason());
        assertEquals("Bike", h.sport());
        assertEquals(180, h.outputSecond(), 1e-9);
    }

    @Test
    void sessionsThatCannotBeMeasuredGetAReasonOrNoRow() throws Exception {
        importInto(aid, row(1, "Run", 1800, "a.fit") + row(2, "Swim", RUN_S, "a.fit") + row(3, "Run", RUN_S, "")
                        + row(4, "Run", RUN_S, "gone.fit") + row(5, "Run", RUN_S, "broken.gpx")
                        + row(6, "Run", RUN_S, "untimed.gpx") + row(7, "Run", RUN_S, "treadmill.fit"),
                Map.of("a.fit", fit(RUN_S, t -> 140, null, true),
                        "broken.gpx", "<gpx><trkpt>".getBytes(StandardCharsets.UTF_8),
                        "untimed.gpx", ("<gpx>" + "<trkpt><hr>140</hr></trkpt>".repeat(5000) + "</gpx>")
                                .getBytes(StandardCharsets.UTF_8),
                        "treadmill.fit", fit(RUN_S, t -> 140, null, false)));

        Map<Long, SessionHalves> halves = halves(aid);
        assertEquals(java.util.Set.of(ID + 6, ID + 7), halves.keySet());
        assertEquals("recording_gaps", halves.get(ID + 6).reason());
        assertEquals("indoor_pace", halves.get(ID + 7).reason());
    }

    @Test
    void importingAgainReplacesTheMeasurementAndAddsNoRow() throws Exception {
        importInto(aid, row(1, "Run", RUN_S, "a.fit"), Map.of("a.fit", fit(RUN_S, t -> 140, null, true)));
        Map<Long, SessionHalves> first = halves(aid);
        importInto(aid, row(1, "Run", RUN_S, "a.fit"), Map.of("a.fit", fit(RUN_S, t -> 140, null, true)));
        assertEquals(first, halves(aid));

        importInto(aid, row(1, "Run", RUN_S, "a.fit"),
                Map.of("a.fit", fit(RUN_S, drifting(RUN_S, 140, 150), null, true)));
        assertEquals(1, halves(aid).size());
        assertEquals(150, halves(aid).get(ID + 1).hrSecond(), 0.1);

        importInto(aid, row(1, "Run", RUN_S, "a.fit"), Map.of("a.fit", fit(RUN_S, t -> 0, null, true)));
        assertEquals("no_hr_data", halves(aid).get(ID + 1).reason());
        assertNull(halves(aid).get(ID + 1).hrSecond());
    }

    @Test
    void aLaterImportWithoutTheFileOrASyncKeepsTheMeasurement() throws Exception {
        importInto(aid, row(1, "Run", RUN_S, "a.fit"), Map.of("a.fit", fit(RUN_S, t -> 140, null, true)));
        Map<Long, SessionHalves> measured = halves(aid);

        importInto(aid, row(1, "Run", RUN_S, ""), Map.of());
        assertEquals(measured, halves(aid));

        QuarkusTransaction.requiringNew().run(() -> sync.upsert(aid, List.of(Map.of("id", ID + 1,
                "type", "Run", "start_date_local", "2024-05-01T07:00:00", "moving_time", RUN_S))));
        assertEquals(measured, halves(aid));
    }

    @Test
    void theSameActivityIdOfAnotherAthleteIsSeparate() throws Exception {
        importInto(aid, row(1, "Run", RUN_S, "a.fit"), Map.of("a.fit", fit(RUN_S, t -> 140, null, true)));
        importInto(other, row(1, "Run", RUN_S, "a.fit"), Map.of("a.fit", fit(RUN_S, t -> 155, null, true)));
        assertEquals(140, halves(aid).get(ID + 1).hrFirst(), 1e-9);
        assertEquals(155, halves(other).get(ID + 1).hrFirst(), 1e-9);

        QuarkusTransaction.requiringNew().run(() -> Activity.delete("athleteId", other));
        assertTrue(halves(other).isEmpty());
        assertEquals(1, halves(aid).size());
    }

    @Test
    void anActivityPrunedByTheSameImportLeavesNothing() throws Exception {
        LocalDate cutoff = LocalDate.of(2024, 6, 1);
        // A date the parser does not understand, so the file is read before the prune.
        String row = row(1, "Run", RUN_S, "a.fit").replace("May 1, 2024, 7:00:00 AM", "2024-05-01T07:00:00Z");
        Map<String, Object> r = sync.importArchive(aid,
                zip(row, Map.of("a.fit", fit(RUN_S, t -> 140, null, true))), cutoff);
        assertEquals(1, r.get("pruned_old"));
        assertTrue(halves(aid).isEmpty());
    }

    @Test
    void aRowOfAnotherVersionIsNotUsedUntilTheNextImport() throws Exception {
        importInto(aid, row(1, "Run", RUN_S, "a.fit"), Map.of("a.fit", fit(RUN_S, t -> 140, null, true)));
        for (int version : new int[] {0, 2}) {
            QuarkusTransaction.requiringNew().run(
                    () -> ActivityHrDrift.update("schemaVersion = ?1 where athleteId = ?2", version, aid));
            assertTrue(halves(aid).isEmpty());
        }
        importInto(aid, row(1, "Run", RUN_S, "a.fit"), Map.of("a.fit", fit(RUN_S, t -> 140, null, true)));
        assertEquals(1, halves(aid).size());
    }

    // ── fixtures ────────────────────────────────────────────────────────────

    /** Heart rate that steps up where the compared part of the session splits. */
    private static IntUnaryOperator drifting(int length, int first, int second) {
        int split = 600 + (length - 900) / 2;
        return t -> t <= split ? first : second;
    }

    private static int athlete() {
        return QuarkusTransaction.requiringNew().call(() -> {
            Athlete a = new Athlete();
            a.persist();
            return a.id;
        });
    }

    private static Map<Long, SessionHalves> halves(int athleteId) {
        return QuarkusTransaction.requiringNew().call(() -> ActivityHrDrift.forAthlete(athleteId));
    }

    private static String row(int n, String type, int movingS, String file) {
        return (ID + n) + ",\"May 1, 2024, 7:00:00 AM\",S" + n + "," + type + "," + movingS + "," + movingS + ","
                + movingS * MPS + "," + (file.isEmpty() ? "" : "activities/" + file) + "\n";
    }

    private void importInto(int athleteId, String rows, Map<String, byte[]> files) throws Exception {
        sync.importArchive(athleteId, zip(rows, files), null);
    }

    private Path zip(String rows, Map<String, byte[]> files) throws Exception {
        Path zip = Files.createTempFile(tmp, "export", ".zip");
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(zip))) {
            put(z, "activities.csv", ("Activity ID,Activity Date,Activity Name,Activity Type,Elapsed Time,Moving Time,"
                    + "Distance,Filename\n" + rows).getBytes(StandardCharsets.UTF_8));
            for (Map.Entry<String, byte[]> f : files.entrySet()) {
                put(z, "activities/" + f.getKey(), f.getValue());
            }
        }
        return zip;
    }

    private static void put(ZipOutputStream z, String name, byte[] data) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        z.write(data);
        z.closeEntry();
    }

    /** Straight north; the file's own time comes first, as in real exports. */
    private static byte[] gpx(int length, IntUnaryOperator hr) {
        StringBuilder sb = new StringBuilder("<gpx xmlns=\"http://www.topografix.com/GPX/1/1\" xmlns:x=\"urn:x\">"
                + "<metadata><time>2020-01-01T00:00:00Z</time></metadata><trk><trkseg>");
        for (int t = 0; t <= length; t += 5) {
            sb.append("<trkpt lat=\"").append(40 + Math.toDegrees(t * MPS / 6_371_000)).append("\" lon=\"-73.9\"><time>")
                    .append(START.plusSeconds(t)).append("</time><extensions><x:hr>").append(hr.applyAsInt(t))
                    .append("</x:hr></extensions></trkpt>");
        }
        return sb.append("</trkseg></trk></gpx>").toString().getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] tcx(int length, IntUnaryOperator hr) {
        StringBuilder sb = new StringBuilder("<TrainingCenterDatabase><Activities><Activity><Lap>"
                + "<DistanceMeters>99999</DistanceMeters><AverageHeartRateBpm><Value>99</Value></AverageHeartRateBpm><Track>");
        for (int t = 0; t <= length; t += 5) {
            sb.append("<Trackpoint><Time>").append(START.plusSeconds(t)).append("</Time><Position><LatitudeDegrees>40")
                    .append("</LatitudeDegrees><LongitudeDegrees>-73</LongitudeDegrees></Position><DistanceMeters>")
                    .append(t * MPS).append("</DistanceMeters><HeartRateBpm><Value>").append(hr.applyAsInt(t))
                    .append("</Value></HeartRateBpm></Trackpoint>");
        }
        return sb.append("</Track></Lap></Activity></Activities></TrainingCenterDatabase>").toString()
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] fit(int length, IntUnaryOperator hr, Integer watts, boolean gps) {
        BufferEncoder enc = new BufferEncoder(Fit.ProtocolVersion.V2_0);
        FileIdMesg fileId = new FileIdMesg();
        fileId.setType(com.garmin.fit.File.ACTIVITY);
        fileId.setManufacturer(Manufacturer.DEVELOPMENT);
        enc.write(fileId);
        for (int t = 0; t <= length; t += 5) {
            RecordMesg r = new RecordMesg();
            r.setTimestamp(new DateTime(Date.from(START.plusSeconds(t))));
            r.setHeartRate((short) hr.applyAsInt(t));
            r.setDistance((float) (t * MPS));
            if (watts != null) {
                r.setPower(watts);
            }
            if (gps) {
                r.setPositionLat(477_218_588);
                r.setPositionLong(-881_000_000);
            }
            enc.write(r);
        }
        return enc.close();
    }
}
